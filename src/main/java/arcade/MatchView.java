package arcade;

import arcade.core.Game;
import arcade.net.Protocol;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.function.Consumer;

/**
 * 네트워크 대전 화면. 기존 경기 화면(Main.Panel)을 remote 모드로 감싸 패키지 밖(arcade.client)에서 쓸 수 있게 한다.
 * 그리기: UDP 수신 스레드(Spectate.Receiver)가 받은 STATE를 EDT에서 화면용 Game에 덮어쓴다.
 * 입력: 키 상태(방향, 풍선, 바늘)가 바뀔 때만 TCP INPUT 한 줄을 보낸다. 판정은 모두 서버가 한다.
 * 아래쪽 줄에는 UDP 수신 상태와 방 나가기 버튼이 있다.
 */
public class MatchView extends JPanel {
    static final int[] MOVE = {KeyEvent.VK_DOWN, KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_UP};   // Game.DIR 순서

    final Main.Panel panel;
    public final JLabel status = new JLabel(" ");
    public final JButton leaveButton = new JButton("방 나가기");
    public final int slot;
    private final Consumer<String> send;        // TCP 송신 (NetClient.send)
    private final Spectate.Receiver receiver;
    private String lastInput = "-1|0|0";        // 서버는 아무 키도 안 눌린 상태로 시작한다고 본다
    private boolean finished;
    private final WindowAdapter focus = new WindowAdapter() {
        @Override public void windowLostFocus(WindowEvent e) { releaseAll(); }   // 키를 뗀 이벤트를 못 받으므로 직접 놓는다
    };

    /**
     * EDT에서 호출한다. host는 이미 TCP로 접속한 서버의 숫자 주소라 이름 조회로 막히지 않는다.
     * UDP 소켓을 열지 못하면 IOException을 그대로 전파한다.
     */
    public MatchView(String host, int udpPort, long seed, Game.Mode mode, Game.Theme theme, int slot, String token,
                     String[] names, Consumer<String> send, Runnable onLeave, boolean animate) throws IOException {
        super(new BorderLayout());
        this.slot = slot; this.send = send;
        panel = new Main.Panel(animate);
        panel.remote = true;
        panel.me = slot;
        panel.theme = theme;
        panel.mode = mode;
        panel.game = new Game(seed, mode, theme, names); // 첫 STATE가 오기 전까지는 시작 배치를 보여 준다
        panel.onKeys = this::keysChanged;
        status.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        leaveButton.setFocusable(false);                 // 버튼이 포커스를 가져가면 방향키가 버튼으로 간다
        leaveButton.addActionListener(e -> onLeave.run());
        JPanel bar = new JPanel(new BorderLayout());
        bar.add(status, BorderLayout.CENTER);
        bar.add(leaveButton, BorderLayout.EAST);
        add(panel, BorderLayout.CENTER);
        add(bar, BorderLayout.SOUTH);
        receiver = new Spectate.Receiver(host, udpPort, token,
                data -> SwingUtilities.invokeLater(() -> { if (!finished) Spectate.apply(panel, data); }),   // 화면 반영은 EDT에서
                text -> SwingUtilities.invokeLater(() -> status.setText("UDP: " + text)));
        receiver.start();
        status.setText("UDP " + host + ":" + udpPort + " 로 HELLO 전송 중, 내 자리 " + (slot + 1) + "번");
    }

    /** 눌린 키 집합에서 프로토콜 상태를 만든다. 방향이 여러 개면 오프라인과 같은 우선순위(아래, 왼쪽, 오른쪽, 위). */
    String inputState() {
        int dir = -1;
        for (int i = 0; i < MOVE.length; i++) if (panel.keys.contains(MOVE[i])) { dir = i; break; }
        return dir + Protocol.SEP + (panel.keys.contains(KeyEvent.VK_SPACE) ? 1 : 0)
                   + Protocol.SEP + (panel.keys.contains(KeyEvent.VK_N) ? 1 : 0);
    }

    /** 키를 누르거나 뗄 때마다 호출된다. 키 반복이나 상관없는 키(M, H 등)는 상태가 같으므로 보내지 않는다. */
    void keysChanged() {
        if (finished) return;
        String now = inputState();
        if (now.equals(lastInput)) return;
        lastInput = now;
        send.accept(Protocol.INPUT + Protocol.SEP + now);
    }

    /** 창이 포커스를 잃으면 눌린 키를 모두 놓은 것으로 보낸다(INPUT|-1|0|0). */
    public void releaseAll() { panel.keys.clear(); keysChanged(); }

    /** RESULT를 받으면 호출한다. 수신을 멈추고 결과를 덮어 그린다. 마지막으로 받은 STATE의 내 상태로 승패 문구를 정한다. */
    public void finish(int winner, String message) {
        if (finished) return;
        finished = true;
        receiver.close();
        panel.keys.clear();
        leaveButton.setEnabled(false);                   // 곧 대기실로 돌아간다
        Game.Player mine = panel.game.players.get(slot);
        panel.game.state = Game.State.FINISHED;
        // winner는 팀 번호(개인전은 자리 번호). 승자가 없을 때 내가 살아 있었으면 무승부, 탈락해 있었으면 패배
        panel.game.result = winner == mine.team ? "YOU WIN!" : winner < 0 && mine.life != Game.Life.OUT ? "DRAW" : "YOU LOSE";
        panel.notice = message;
        status.setText("경기 종료: " + message);
        panel.repaint();
    }

    /** 화면을 떠날 때 호출한다. 수신 스레드, 화면 타이머, 소리 스레드를 모두 정리한다. */
    public void close() {
        if (!finished) { finished = true; receiver.close(); }
        panel.timer.stop();
        panel.sound.close();
    }

    public Game game() { return panel.game; }
    public Spectate.Receiver receiver() { return receiver; }

    /** 창 없이 화면을 PNG로 저장한다(확인용). */
    public void render(java.io.File file) throws IOException { panel.setSize(Main.Panel.W, Main.Panel.H); panel.render(file); }

    @Override public void addNotify() {
        super.addNotify();
        Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) w.addWindowFocusListener(focus);
        panel.requestFocusInWindow();
    }

    @Override public void removeNotify() {
        Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) w.removeWindowFocusListener(focus);
        super.removeNotify();
    }
}
