package arcade.server;

import arcade.net.Protocol;
import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Vector;

/** 접속 요청만 받는 main 스레드 + 클라이언트마다 ClientHandler 스레드 1개 + 경기 중인 방마다 Match 틱 스레드 1개. */
public class GameServer {
    static final List<ClientHandler> clients = new Vector<>();   // 여러 서비스 스레드가 동시에 add/remove
    static final Rooms rooms = new Rooms(clients);
    static final Nicknames names = new Nicknames();                // 접속 중인 닉네임. JOIN에서 중복을 거절한다

    public static void main(String[] args) {
        int port, udpPort;
        try {
            port = args.length > 0 ? Integer.parseInt(args[0]) : Protocol.PORT;
            udpPort = args.length > 1 ? Integer.parseInt(args[1]) : Protocol.UDP_PORT;
        } catch (NumberFormatException e) { System.out.println("[SERVER] 포트는 숫자여야 합니다: " + String.join(" ", args)); return; }
        try { serve(port, udpPort); }
        catch (BindException e) {                                // IOException의 하위 클래스이므로 먼저 잡는다
            System.out.println("[SERVER] " + port + "번 포트를 이미 다른 프로그램이 사용 중입니다. 다른 포트로 실행하세요.");
        } catch (IOException e) {
            System.out.println("[SERVER] 서버 소켓 오류로 종료: " + e.getMessage());
        }
    }

    /** 서버 소켓을 열지 못하면 여기서 처리할 방법이 없으므로 호출한 쪽(main)으로 전파한다. */
    static void serve(int port, int udpPort) throws IOException {
        try (ServerSocket server = new ServerSocket(port)) {
            MatchUdp udp;
            try { udp = new MatchUdp(udpPort); }                 // 모든 방이 함께 쓰는 UDP 소켓
            catch (SocketException e) {                          // BindException 포함. 경기 상태를 보낼 수 없으니 서버를 열지 않는다
                System.out.println("[SERVER] UDP " + udpPort + "번 포트를 열 수 없습니다(" + e.getMessage() + "). 다른 포트로 실행하세요.");
                return;
            }
            rooms.udp = udp;
            udp.start();
            System.out.println("[SERVER] " + port + "번 포트에서 대기 중 (경기 상태는 UDP " + udp.port() + "번)");
            try {
                while (true) {
                    Socket socket = server.accept();             // 접속이 올 때까지 블로킹
                    ClientHandler handler = new ClientHandler(socket, rooms, clients, names);
                    clients.add(handler);
                    handler.start();                             // 클라이언트 전용 서비스 스레드
                    System.out.println("[SERVER] 접속: " + socket.getInetAddress() + " 현재 " + clients.size() + "명");
                }
            } finally {
                udp.close();                                     // accept가 예외로 끝나면 UDP 소켓도 닫는다
            }
        }
    }
}
