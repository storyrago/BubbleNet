package arcade.client;

import arcade.net.Protocol;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;

/** 서버 주소, 포트, 닉네임을 입력받아 접속하는 첫 화면의 내용. 창 없이도(헤드리스) 그릴 수 있다. */
public class LoginPanel extends JPanel {
    public final JTextField hostField = new JTextField("localhost");
    public final JTextField portField = new JTextField(String.valueOf(Protocol.PORT));
    public final JTextField nickField = new JTextField();
    public final JButton connectButton = new JButton("접속");
    public final JLabel status = new JLabel(" ");

    final JFrame owner;
    /** 접속에 성공하면 EDT에서 호출된다. 기본 동작은 대기실 창 열기. 테스트에서는 바꿔 끼운다. */
    public java.util.function.Consumer<LobbyPanel> onConnected;

    public LoginPanel(JFrame owner) {
        super(new BorderLayout(10, 10));
        this.owner = owner;
        onConnected = lobby -> { new LobbyFrame(lobby).setVisible(true); if (owner != null) owner.dispose(); };
        build();
        connectButton.addActionListener(e -> connect());
        nickField.addActionListener(e -> connect());
    }

    void build() {
        JPanel root = this;
        JPanel form = new JPanel(new GridLayout(3, 2, 8, 8));
        form.add(new JLabel("서버 주소")); form.add(hostField);
        form.add(new JLabel("포트"));      form.add(portField);
        form.add(new JLabel("닉네임"));    form.add(nickField);
        root.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        JLabel title = new JLabel("BubbleNet", SwingConstants.CENTER);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        root.add(title, BorderLayout.NORTH);
        root.add(form, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(connectButton, BorderLayout.EAST);
        south.add(status, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        root.setPreferredSize(new Dimension(420, 200));
    }

    /** 포트 입력값 검사. NumberFormatException은 IllegalArgumentException의 하위 클래스라 한 종류로 묶인다. */
    static int parsePort(String text) {
        int port = Integer.parseInt(text.trim());
        if (port < 1 || port > 65535) throw new IllegalArgumentException("범위 밖: " + port);
        return port;
    }

    /** 버튼을 누르면 EDT에서 실행된다. 입력값만 여기서 검사하고, 오래 걸릴 수 있는 연결은 별도 스레드에 맡긴다. */
    public void connect() {
        String nick = nickField.getText().trim(), host = hostField.getText().trim();
        if (nick.isEmpty()) { status.setText("닉네임을 입력하세요"); return; }
        int port;
        try { port = parsePort(portField.getText()); }
        catch (IllegalArgumentException ex) { status.setText("포트는 1~65535 사이의 숫자여야 합니다"); return; }
        LobbyPanel lobby = new LobbyPanel(nick);
        connectButton.setEnabled(false);
        status.setText("접속 중...");
        Thread worker = new Thread(() -> {
            try {
                lobby.net.connect(host, port, nick);                         // 연결과 JOIN 응답까지. 각각 최대 3초
                SwingUtilities.invokeLater(() -> onConnected.accept(lobby)); // 대기실 창을 연다
            } catch (IOException ex) {                                       // 체크 예외: 반드시 처리해야 컴파일된다
                SwingUtilities.invokeLater(() -> {
                    status.setText(NetClient.describe(ex));
                    connectButton.setEnabled(true);
                    if (ex instanceof NetClient.JoinRejectedException) {     // 닉네임만 고쳐 다시 시도할 수 있게 한다
                        nickField.requestFocusInWindow(); nickField.selectAll();
                    }
                });
            }
        }, "connect");
        worker.setDaemon(true);
        worker.start();
    }
}
