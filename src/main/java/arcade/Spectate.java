package arcade;

import arcade.core.Game;
import arcade.core.StateCodec;
import arcade.net.BadMessageException;
import arcade.net.Protocol;
import javax.swing.*;
import java.awt.Dimension;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.function.Consumer;

/**
 * UDP로 받은 경기 상태를 기존 경기 화면(Main.Panel)에 그대로 그리는 관전 클라이언트(시험용).
 * 규칙 판정은 하지 않는다. 서버가 보낸 값을 덮어쓰고, 다음 패킷이 올 때까지 남은 시간 값만 스스로 줄인다.
 */
public final class Spectate {
    private Spectate() {}

    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : Protocol.UDP_PORT;
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("BubbleNet 관전 (UDP)");
            Main.Panel panel = new Main.Panel(true);
            panel.remote = true;
            frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
            frame.setContentPane(panel); frame.pack(); frame.setMinimumSize(new Dimension(800, 600));
            frame.setLocationRelativeTo(null); frame.setVisible(true);
            try {
                Receiver receiver = new Receiver(host, port,
                        data -> SwingUtilities.invokeLater(() -> apply(panel, data)),            // 화면 반영은 EDT에서
                        text -> SwingUtilities.invokeLater(() -> frame.setTitle("BubbleNet 관전 (UDP) - " + text)));
                receiver.start();
            } catch (IOException e) {
                frame.setTitle("BubbleNet 관전 (UDP) - 시작 실패: " + e.getMessage());
            }
        });
    }

    /** EDT에서 실행된다. 형식이 틀린 패킷은 버리고 직전 화면을 유지한다. */
    static void apply(Main.Panel panel, byte[] data) {
        try { panel.game = StateCodec.decode(data, data.length, panel.game); }
        catch (BadMessageException e) { System.out.println("[SPECTATE] 버린 패킷: " + e.getMessage()); }
    }

    /** 패킷 사이의 화면 프레임에서 호출한다. 판정 없이 시간 값만 dt만큼 진행시킨다. */
    static void advance(Game g, double dt) {
        if (g.state == Game.State.READY) { g.countdown = Math.max(0, g.countdown - dt); return; }
        if (g.state != Game.State.PLAYING) return;
        g.remaining = Math.max(0, g.remaining - dt);
        for (Game.Player p : g.players) {
            p.motion = Math.max(0, p.motion - dt);
            p.invulnerable = Math.max(0, p.invulnerable - dt);
            if (p.moving()) p.walk += dt / .06;
            if (p.life == Game.Life.TRAPPED) p.trapped = Math.max(0, p.trapped - dt);
        }
        for (Game.Bomb b : g.bombs) b.fuse = Math.max(0, b.fuse - dt);
        for (Iterator<Game.Blast> it = g.blasts.iterator(); it.hasNext();) { Game.Blast b = it.next(); b.ttl -= dt; if (b.ttl <= 0) it.remove(); }
    }

    /** UDP 수신 전용 스레드. 1초마다 HELLO를 다시 보내 서버가 구독을 유지하게 한다. */
    public static final class Receiver extends Thread {
        public static final int SILENCE_MS = 1000;
        private final DatagramSocket socket = new DatagramSocket();      // 포트는 운영체제가 정해 준다
        private final InetSocketAddress server;
        private final Consumer<byte[]> onState;
        private final Consumer<String> onStatus;
        private final int bufferSize;
        private volatile boolean running = true;
        public volatile int received, outOfOrder, lost, bad, silences, lastSeq;

        private final byte[] hello, bye;             // 관전은 "HELLO"와 "BYE", 대전은 "HELLO|token"과 "BYE|token"

        public Receiver(String host, int port, Consumer<byte[]> onState, Consumer<String> onStatus) throws IOException {
            this(host, port, StateCodec.MAX_PACKET, Protocol.HELLO, onState, onStatus);
        }

        public Receiver(String host, int port, int bufferSize, Consumer<byte[]> onState, Consumer<String> onStatus) throws IOException {
            this(host, port, bufferSize, Protocol.HELLO, onState, onStatus);
        }

        /** 대전용. START로 받은 token을 HELLO에 붙여 서버가 방과 자리를 찾을 수 있게 한다. */
        public Receiver(String host, int port, String token, Consumer<byte[]> onState, Consumer<String> onStatus) throws IOException {
            this(host, port, StateCodec.MAX_PACKET, Protocol.join(Protocol.HELLO, token), onState, onStatus);
        }

        private Receiver(String host, int port, int bufferSize, String hello, Consumer<byte[]> onState, Consumer<String> onStatus) throws IOException {
            super("udp-receiver");
            this.server = new InetSocketAddress(InetAddress.getByName(host), port);   // UnknownHostException 가능
            this.bufferSize = bufferSize; this.onState = onState; this.onStatus = onStatus;
            this.hello = hello.getBytes(StandardCharsets.UTF_8);
            this.bye = (Protocol.BYE + hello.substring(Protocol.HELLO.length())).getBytes(StandardCharsets.UTF_8);
            socket.setSoTimeout(SILENCE_MS);         // receive가 1초 넘게 막히면 SocketTimeoutException
            setDaemon(true);
        }

        private void hello() throws IOException {
            socket.send(new DatagramPacket(hello, hello.length, server));
        }

        @Override public void run() {
            byte[] buffer = new byte[bufferSize];
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            long lastHello = 0;
            boolean silent = false;
            while (running) {
                try {
                    if (System.nanoTime() - lastHello > 1_000_000_000L) { hello(); lastHello = System.nanoTime(); }
                    packet.setLength(buffer.length);
                    socket.receive(packet);
                    int seq = StateCodec.seq(packet.getData(), packet.getLength());
                    boolean resync = silent || received == 0;   // 조용했다가 다시 오면 서버가 새로 시작했을 수 있다: 번호를 새로 맞춘다
                    if (silent) { silent = false; onStatus.accept("수신 재개 (seq " + seq + "부터)"); }
                    if (!resync && seq <= lastSeq) { outOfOrder++; continue; }        // 늦게 온 옛 상태는 버린다
                    if (!resync) lost += seq - lastSeq - 1;
                    lastSeq = seq; received++;
                    byte[] copy = new byte[packet.getLength()];                       // 버퍼는 다음 수신에 다시 쓰이므로 복사
                    System.arraycopy(packet.getData(), 0, copy, 0, copy.length);
                    onState.accept(copy);
                } catch (SocketTimeoutException e) {       // UDP에는 readLine null이 없다: 조용하면 끊긴 것으로 본다
                    silences++; silent = true;
                    onStatus.accept("서버 응답 없음 (" + silences + "초째), HELLO 재전송 중");
                    lastHello = 0;
                } catch (BadMessageException e) {
                    bad++;
                    if (bad == 1) onStatus.accept("버린 패킷: " + e.getMessage());
                } catch (IOException e) {
                    if (running) onStatus.accept("수신 오류: " + e.getMessage());
                    break;
                }
            }
        }

        public void close() {
            running = false;
            try { socket.send(new DatagramPacket(bye, bye.length, server)); }
            catch (IOException ignored) {}
            socket.close();
        }
    }
}
