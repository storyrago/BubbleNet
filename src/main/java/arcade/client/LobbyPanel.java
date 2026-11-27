package arcade.client;

import arcade.Game;
import arcade.MatchView;
import arcade.net.BadMessageException;
import arcade.net.Protocol;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;

/**
 * 방 목록, 참가자 목록, 채팅창의 내용. handle()은 항상 EDT에서 실행된다.
 * START를 받으면 같은 창의 내용을 경기 화면(MatchView)으로 바꾸고, RESULT 뒤에는 대기실 화면으로 되돌린다.
 */
public class LobbyPanel extends JPanel {
    public final NetClient net;
    public final String nickname;
    final DefaultListModel<String> roomModel = new DefaultListModel<>();
    final DefaultListModel<String> memberModel = new DefaultListModel<>();
    public final JList<String> roomList = new JList<>(roomModel);
    public final JList<String> memberList = new JList<>(memberModel);
    public final JTextArea chatArea = new JTextArea();
    public final JTextField inputField = new JTextField();
    final JButton createButton = new JButton("방 만들기");
    final JButton joinButton = new JButton("입장");
    final JButton startButton = new JButton("게임 시작");
    final JPanel lobbyView = new JPanel(new BorderLayout(8, 8));   // 대기실 화면. 경기 중에는 떼어 둔다
    public MatchView match;                                         // 경기 중일 때만 null이 아님
    public static final int RESULT_DELAY_MS = 3000;                 // 결과를 보여 주는 시간
    public boolean animate = true;                                  // 테스트(헤드리스)에서는 화면 타이머 없이 만든다

    public LobbyPanel(String nickname) {
        super(new BorderLayout());
        this.nickname = nickname;
        this.net = new NetClient(this::handle, this::disconnected);
        build();
    }

    void handle(String[] f) {                 // EDT에서 실행됨
        try {
            apply(f);
        } catch (BadMessageException e) {     // 형식이 틀린 메시지 하나 때문에 화면 갱신이 멈추지 않게 한다
            chatArea.append("! 해석할 수 없는 메시지: " + e.getMessage() + "\n");
        }
        chatArea.setCaretPosition(chatArea.getDocument().getLength());   // 자동 스크롤
    }

    /** 필드 개수를 먼저 확인(need)한 뒤에 f[1], f[2]를 읽는다. 모자라면 체크 예외가 handle로 전파된다. */
    private void apply(String[] f) throws BadMessageException {
        switch (f[0]) {
            case Protocol.CHAT:       Protocol.need(f, 3); chatArea.append(f[1] + ": " + f[2] + "\n"); break;
            case Protocol.SYS:        Protocol.need(f, 2); chatArea.append("* " + f[1] + "\n"); break;
            case Protocol.ERR:        Protocol.need(f, 2); chatArea.append("! 서버가 거절함: " + f[1] + "\n"); break;
            case Protocol.ROOM_STATE: Protocol.need(f, 3); memberModel.clear();
                                      for (String n : f[2].split(",")) memberModel.addElement(n);
                                      startButton.setEnabled(!memberModel.isEmpty());   // 방에 있을 때만. 방장이 아니면 서버가 ERR로 거절
                                      break;
            case Protocol.START:      startMatch(f); break;
            case Protocol.RESULT:     Protocol.need(f, 3);
                                      int winner = Protocol.intField(f, 1);
                                      chatArea.append("* 경기 종료: " + f[2] + "\n");
                                      if (match == null) break;          // 경기 화면이 없으면 안내만 남긴다
                                      match.finish(winner, f[2]);
                                      MatchView ended = match;
                                      Timer back = new Timer(RESULT_DELAY_MS, e -> { if (match == ended) showLobby(); });
                                      back.setRepeats(false); back.start();   // Swing Timer라 EDT에서 실행된다
                                      break;
            case Protocol.ROOM_LIST:  Protocol.need(f, 2);
                                      java.util.List<String> rows = new java.util.ArrayList<>();
                                      for (String r : f[1].split(";")) if (!r.isEmpty()) {
                                          String[] c = r.split(",");
                                          if (c.length < 3) throw new BadMessageException("ROOM_LIST: 방 정보가 모자람 \"" + r + "\"");
                                          rows.add(c[0] + " " + c[1] + " (" + c[2] + "명)");
                                      }
                                      roomModel.clear();           // 전부 해석된 뒤에만 기존 목록을 지운다
                                      for (String row : rows) roomModel.addElement(row);
                                      break;
            default:                  throw new BadMessageException("알 수 없는 메시지 종류 \"" + f[0] + "\"");
        }
    }

    /** START|seed|theme|udpPort|slot|token|닉0,닉1,닉2,닉3 을 모두 해석한 뒤에만 화면을 바꾼다. */
    private void startMatch(String[] f) throws BadMessageException {
        Protocol.need(f, 7);
        long seed;
        try { seed = Long.parseLong(f[1].trim()); }
        catch (NumberFormatException e) { throw new BadMessageException("START: seed가 숫자가 아님 \"" + f[1] + "\""); }
        Game.Theme theme;
        try { theme = Game.Theme.valueOf(f[2]); }
        catch (IllegalArgumentException e) { throw new BadMessageException("START: 알 수 없는 맵 \"" + f[2] + "\""); }
        int udpPort = Protocol.intField(f, 3), slot = Protocol.intField(f, 4);
        if (udpPort < 1 || udpPort > 65535) throw new BadMessageException("START: UDP 포트 범위 밖 " + udpPort);
        if (slot < 0 || slot > 3) throw new BadMessageException("START: 자리 번호 범위 밖 " + slot);
        String[] names = f[6].split(",", -1);                       // AI 자리의 빈 문자열도 유지
        if (names.length != 4) throw new BadMessageException("START: 닉 목록이 4개가 아님 \"" + f[6] + "\"");
        if (names[slot].isEmpty()) throw new BadMessageException("START: 내 자리 " + slot + "가 AI로 되어 있음");
        MatchView view;
        try {
            view = new MatchView(net.host(), udpPort, seed, theme, slot, f[5], names, net::send, animate);
        } catch (IOException e) {                                   // UDP 소켓을 열지 못함: 대기실에 남는다
            chatArea.append("! 경기 화면을 열 수 없음: " + e.getMessage() + "\n");
            return;
        }
        if (match != null) match.close();
        match = view;
        chatArea.append("* 경기 시작: " + (slot + 1) + "번 자리, 맵 " + theme + "\n");
        swap(match);
    }

    /** 경기 화면을 정리하고 대기실 화면으로 돌아간다. 서버가 보내는 ROOM_STATE로 참가자 목록이 갱신된다. */
    public void showLobby() {
        if (match != null) { match.close(); match = null; }
        swap(lobbyView);
        inputField.requestFocusInWindow();
    }

    private void swap(JComponent view) {
        removeAll();
        add(view, BorderLayout.CENTER);
        revalidate(); repaint();
        Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) w.pack();                                    // 대기실 640x420 / 경기 800x600 크기에 맞춘다
    }

    void disconnected() {
        if (match != null) showLobby();
        chatArea.append("* 서버 연결이 끊어졌습니다\n");
        inputField.setEnabled(false);
        createButton.setEnabled(false); joinButton.setEnabled(false); startButton.setEnabled(false);
    }

    void build() {
        JPanel root = lobbyView;
        add(lobbyView, BorderLayout.CENTER);
        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        startButton.setEnabled(false);

        JPanel left = new JPanel(new BorderLayout(4, 4));
        left.setBorder(BorderFactory.createTitledBorder("방 목록"));
        left.add(new JScrollPane(roomList), BorderLayout.CENTER);
        JPanel leftButtons = new JPanel(new GridLayout(1, 2, 4, 4));
        leftButtons.add(createButton); leftButtons.add(joinButton);
        left.add(leftButtons, BorderLayout.SOUTH);
        left.setPreferredSize(new Dimension(200, 0));

        JPanel members = new JPanel(new BorderLayout());
        members.setBorder(BorderFactory.createTitledBorder("참가자"));
        members.add(new JScrollPane(memberList), BorderLayout.CENTER);
        members.setPreferredSize(new Dimension(0, 110));

        JPanel chat = new JPanel(new BorderLayout(4, 4));
        chat.setBorder(BorderFactory.createTitledBorder("채팅"));
        chat.add(new JScrollPane(chatArea), BorderLayout.CENTER);
        chat.add(inputField, BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(4, 4));
        right.add(members, BorderLayout.NORTH);
        right.add(chat, BorderLayout.CENTER);

        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        root.add(left, BorderLayout.WEST);
        root.add(right, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bottom.add(startButton);
        root.add(bottom, BorderLayout.SOUTH);
        root.setPreferredSize(new Dimension(640, 420));

        inputField.addActionListener(e -> {               // Enter 키
            String text = inputField.getText().trim();
            if (!text.isEmpty()) { net.send(Protocol.join(Protocol.CHAT, text)); inputField.setText(""); }
        });
        createButton.addActionListener(e -> {
            String name = JOptionPane.showInputDialog(this, "방 이름", nickname + "의 방");
            if (name != null && !name.trim().isEmpty()) net.send(Protocol.join(Protocol.ROOM_CREATE, name.trim()));
        });
        startButton.addActionListener(e -> net.send(Protocol.START));
        joinButton.addActionListener(e -> {
            String sel = roomList.getSelectedValue();
            if (sel != null) net.send(Protocol.join(Protocol.ROOM_JOIN, sel.split(" ")[0]));
        });
    }
}
