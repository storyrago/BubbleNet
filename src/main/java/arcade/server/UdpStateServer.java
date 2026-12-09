package arcade.server;

import arcade.core.Game;
import arcade.core.StateCodec;
import arcade.net.Protocol;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;

/**
 * UDP로 경기 상태를 보내 보는 시험용 서버. 경기 1개를 60Hz로 진행하고 sendEvery틱마다 STATE를 보낸다.
 * UDP에는 연결이 없으므로 HELLO 데이터그램을 보낸 주소를 구독자로 기억하고, 3초 동안 HELLO가 없으면 지운다.
 * Game 객체는 틱을 돌리는 스레드 하나만 접근한다. 수신 스레드는 구독자 목록(ConcurrentHashMap)만 건드린다.
 */
public class UdpStateServer {
    static final long STALE_NANOS = 3_000_000_000L;
    private final DatagramSocket socket;
    private final Map<SocketAddress, Long> subscribers = new ConcurrentHashMap<>();
    private final long seed;
    private final int sendEvery;
    private volatile boolean running = true;
    public volatile int sentPackets, lastSize;

    public UdpStateServer(int port, long seed, int sendEvery) throws SocketException {
        this.socket = new DatagramSocket(port);      // 포트가 사용 중이면 BindException(SocketException의 하위)
        this.seed = seed; this.sendEvery = sendEvery;
    }

    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : Protocol.UDP_PORT;
        try {
            UdpStateServer server = new UdpStateServer(port, 7, 3);
            System.out.println("[UDP] " + port + "번 포트에서 HELLO 대기, 초당 20회 STATE 전송");
            server.run(0);
        } catch (SocketException e) {
            System.out.println("[UDP] 소켓을 열 수 없음: " + e.getMessage());
        }
    }

    /** seconds초 동안 실행한다. 0 이하이면 close()가 호출될 때까지 계속한다. */
    public void run(double seconds) {
        Thread listener = new Thread(this::listen, "udp-listener");
        listener.setDaemon(true); listener.start();
        Game game = new Game(seed, Game.Mode.SOLO, Game.Theme.VILLAGE, 0);
        Random input = new Random(seed);             // 아직 INPUT 메시지가 없어서 1번 플레이어는 임의 입력으로 대신한다
        long next = System.nanoTime(), finishedAt = 0;
        int seq = 0, round = 0;
        for (int tick = 1; running && (seconds <= 0 || tick <= seconds * 60); tick++) {
            Game.Player me = game.players.get(0);
            if (input.nextInt(90) == 0) game.place(me);
            game.move(me, input.nextInt(4));
            game.update(1.0 / 60);
            if (game.state == Game.State.FINISHED && ++finishedAt > 180) {   // 결과를 3초 보여 주고 다음 경기
                game = new Game(seed + ++round, Game.Mode.SOLO, Game.Theme.VILLAGE, 0); finishedAt = 0;
            }
            if (tick % sendEvery == 0) broadcast(StateCodec.encode(game, ++seq));
            next += 16_666_667L;
            long wait = next - System.nanoTime();
            if (wait > 0) LockSupport.parkNanos(wait);
        }
        close();
    }

    private void broadcast(byte[] data) {
        long now = System.nanoTime();
        lastSize = data.length;
        for (Map.Entry<SocketAddress, Long> s : subscribers.entrySet()) {
            if (now - s.getValue() > STALE_NANOS) {
                subscribers.remove(s.getKey());
                System.out.println("[UDP] 3초간 HELLO 없음 -> 구독 해제 " + s.getKey());
                continue;
            }
            try {
                socket.send(new DatagramPacket(data, data.length, s.getKey()));   // 받는 쪽 주소는 패킷마다 지정
                sentPackets++;
            } catch (IOException e) {
                if (running) System.out.println("[UDP] 전송 오류 " + s.getKey() + ": " + e.getMessage());
            }
        }
    }

    private void listen() {
        byte[] buffer = new byte[64];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (running) {
            try {
                packet.setLength(buffer.length);                 // receive가 길이를 줄여 놓으므로 매번 되돌린다
                socket.receive(packet);                          // 데이터그램이 올 때까지 블로킹
                String message = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                SocketAddress from = packet.getSocketAddress();  // 보낸 쪽 IP와 포트는 패킷 안에 들어 있다
                if (message.equals(Protocol.HELLO)) {
                    if (subscribers.put(from, System.nanoTime()) == null) System.out.println("[UDP] 구독 시작 " + from);
                } else if (message.equals(Protocol.BYE)) {
                    if (subscribers.remove(from) != null) System.out.println("[UDP] 구독 종료 " + from);
                }
            } catch (IOException e) {                            // close()가 소켓을 닫으면 receive가 SocketException을 던진다
                if (running) System.out.println("[UDP] 수신 오류: " + e.getMessage());
            }
        }
    }

    public int subscriberCount() { return subscribers.size(); }

    public void close() { running = false; socket.close(); }
}
