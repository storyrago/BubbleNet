package arcade.server;

import arcade.net.Protocol;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 모든 방의 경기가 함께 쓰는 UDP 소켓 하나. 받는 쪽 주소는 패킷마다 지정하므로 소켓 하나로 여러 방에 보낼 수 있다.
 * 수신 스레드는 HELLO|token을 받아 token에 해당하는 경기와 자리를 찾고, 보낸 주소를 그 경기에 알려 주기만 한다.
 * token은 START로 TCP에만 알려 주는 추측 불가능한 문자열이라서, 남의 자리 주소를 UDP로 바꿔치기할 수 없다.
 */
public class MatchUdp {
    /** token 하나가 가리키는 경기와 자리. */
    private record Seat(Match match, int slot) {}

    private final DatagramSocket socket;
    private final Map<String, Seat> seats = new ConcurrentHashMap<>();   // 여러 방 스레드가 등록/해제, 수신 스레드가 조회
    private final SecureRandom random = new SecureRandom();
    private volatile boolean running = true;

    MatchUdp(int port) throws SocketException {
        socket = new DatagramSocket(port);           // 포트가 사용 중이면 BindException(SocketException의 하위)
    }

    int port() { return socket.getLocalPort(); }

    void start() {
        Thread listener = new Thread(this::listen, "match-udp");
        listener.setDaemon(true); listener.start();
    }

    /** 자리 하나에 새 token을 만들어 등록한다. 16바이트 난수를 16진수 32자로 바꾼 것. */
    String register(Match match, int slot) {
        while (true) {
            byte[] b = new byte[16];
            random.nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            String token = sb.toString();
            if (seats.putIfAbsent(token, new Seat(match, slot)) == null) return token;
        }
    }

    void unregister(String token) { if (token != null) seats.remove(token); }

    /** 방 스레드들이 동시에 호출한다. 한 명에게 보내지 못해도 다른 사람에게는 계속 보내야 하므로 예외는 여기서 처리한다. */
    void send(byte[] data, SocketAddress to) {
        try {
            socket.send(new DatagramPacket(data, data.length, to));
        } catch (IOException e) {
            if (running) System.out.println("[UDP] 전송 오류 " + to + ": " + e.getMessage());
        }
    }

    private void listen() {
        byte[] buffer = new byte[128];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (running) {
            try {
                packet.setLength(buffer.length);                 // receive가 길이를 줄여 놓으므로 매번 되돌린다
                socket.receive(packet);                          // 데이터그램이 올 때까지 블로킹
                String[] f = Protocol.parse(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8));
                Seat seat = f.length == 2 ? seats.get(f[1]) : null;
                if (seat == null) continue;                      // 형식이 틀리거나 모르는 token: 답하지 않고 버린다
                if (f[0].equals(Protocol.HELLO)) seat.match.hello(seat.slot, packet.getSocketAddress());
                else if (f[0].equals(Protocol.BYE)) seat.match.bye(seat.slot);
            } catch (IOException e) {                            // close()가 소켓을 닫으면 receive가 SocketException을 던진다
                if (running) System.out.println("[UDP] 수신 오류: " + e.getMessage());
            }
        }
    }

    void close() { running = false; socket.close(); }
}
