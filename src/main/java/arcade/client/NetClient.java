package arcade.client;

import arcade.net.Protocol;
import javax.swing.SwingUtilities;
import java.io.*;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.function.Consumer;

/** 소켓 연결, 송신, 수신 전용 스레드. 화면 갱신은 항상 EDT로 넘긴다. */
public class NetClient {
    public static final int CONNECT_TIMEOUT_MS = 3000;
    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private final Consumer<String[]> onMessage;      // 화면 쪽 콜백
    private final Runnable onDisconnect;

    /** 서버가 JOIN을 거절했을 때(닉네임 중복 등). 연결은 됐지만 입장하지 못한 경우라 연결 실패와 구분한다. */
    public static class JoinRejectedException extends IOException {
        public JoinRejectedException(String reason) { super(reason); }
    }

    public NetClient(Consumer<String[]> onMessage, Runnable onDisconnect) {
        this.onMessage = onMessage; this.onDisconnect = onDisconnect;
    }

    /**
     * 연결 실패는 코드가 맞아도 일어날 수 있는 일이라 여기서 잡지 않고 화면 쪽으로 전파한다(throws).
     * 응답이 없는 주소는 3초 뒤 SocketTimeoutException으로 끝난다. 오래 걸릴 수 있으므로 EDT에서 호출하지 않는다.
     * JOIN의 응답 한 줄까지 여기서 읽는다. 거절(ERR)이면 소켓을 닫고 JoinRejectedException을 던져 대기실 화면이 열리지 않게 한다.
     */
    public void connect(String host, int port, String nickname) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);   // 3-way handshake
        } catch (IOException e) {
            s.close();                                       // 실패한 소켓은 닫고 예외는 그대로 다시 던진다
            throw e;
        }
        socket = s;
        in  = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
        out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), "UTF-8"), true);
        System.out.println("[CLIENT] " + host + ":" + port + " 연결 성공, 닉네임 " + nickname);
        send(Protocol.join(Protocol.JOIN, nickname));
        socket.setSoTimeout(CONNECT_TIMEOUT_MS);             // JOIN의 응답도 3초까지만 기다린다
        String first;
        try { first = in.readLine(); }
        catch (IOException e) { socket.close(); throw e; }
        if (first == null) { socket.close(); throw new IOException("서버가 응답 없이 연결을 닫음"); }
        String[] answer = Protocol.parse(first);
        if (answer[0].equals(Protocol.ERR)) {
            socket.close();
            throw new JoinRejectedException(answer.length > 1 ? answer[1] : first);
        }
        socket.setSoTimeout(0);                              // 이후의 readLine은 기한 없이 기다린다
        System.out.println("[CLIENT] 수신: " + first);
        SwingUtilities.invokeLater(() -> onMessage.accept(answer));
        Thread reader = new Thread(this::readLoop, "net-reader");
        reader.setDaemon(true);                              // 창이 닫히면 같이 종료
        reader.start();
    }

    /** 예외 종류별 안내문. 하위 클래스를 먼저 검사해야 한다(모두 IOException의 하위 클래스). */
    public static String describe(IOException e) {
        if (e instanceof JoinRejectedException)  return "입장 거절: " + e.getMessage();
        if (e instanceof UnknownHostException)   return "서버 주소를 찾을 수 없습니다: " + e.getMessage();
        if (e instanceof ConnectException)       return "서버가 실행 중이 아니거나 포트가 다릅니다 (" + e.getMessage() + ")";
        if (e instanceof SocketTimeoutException) return "서버가 " + CONNECT_TIMEOUT_MS / 1000 + "초 동안 응답하지 않습니다";
        return "접속 실패: " + e.getMessage();
    }

    private void readLoop() {
        String reason = "서버가 연결을 닫음 (readLine null)";
        try {
            String line;
            while ((line = in.readLine()) != null) {
                System.out.println("[CLIENT] 수신: " + line);
                String[] f = Protocol.parse(line);
                SwingUtilities.invokeLater(() -> onMessage.accept(f));   // UI 갱신은 EDT에서
            }
        } catch (IOException e) { reason = "통신 오류 " + e.getMessage(); }
        System.out.println("[CLIENT] 서버 연결 종료 감지: " + reason);
        SwingUtilities.invokeLater(onDisconnect);
    }

    public void send(String msg) {
        if (out != null) { System.out.println("[CLIENT] 송신: " + msg); out.println(msg); }
    }

    /** 접속한 서버의 숫자 주소. 경기 상태를 받는 UDP도 같은 호스트로 보낸다(이름 조회 없이 바로 쓸 수 있다). */
    public String host() { return socket == null ? null : socket.getInetAddress().getHostAddress(); }

    public void close() { try { if (socket != null) socket.close(); } catch (IOException ignored) {} }
}
