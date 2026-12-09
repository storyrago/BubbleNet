package arcade.client;

import arcade.core.Game;
import arcade.MatchView;
import arcade.net.BadMessageException;
import arcade.net.Protocol;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;

/**
 * 방 목록, 참가자 목록, 채팅창의 내용. handle()은 항상 EDT에서 실행된다.
 * START를 받으면 같은 창의 내용을 경기 화면(MatchView)으로 바꾸고, RESULT 뒤에는 대기실 화면으로 되돌린다.
 * 방장인지는 서버가 ROOM_STATE의 마지막 필드로 알려 준다. 방장에게만 시작 버튼과 맵·모드 선택이 켜진다.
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
    public final JButton startButton = new JButton("게임 시작");
    public final JButton leaveButton = new JButton("방 나가기");
    static final String[] MODES = {Protocol.FREE, Protocol.TEAM};     // modeBox의 항목 순서와 같다
    public final JComboBox<String> themeBox = new JComboBox<>(new String[] {"빌리지", "포레스트", "캔디"});   // Game.Theme 순서
    public final JComboBox<String> modeBox = new JComboBox<>(new String[] {"개인전", "팀전 (1·2번 대 3·4번)"});
    final JLabel roomLabel = new JLabel("방에 들어가 있지 않습니다");
    public boolean host;                                            // 서버가 마지막 ROOM_STATE로 알려 준 값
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
            case Protocol.ROOM_STATE: Protocol.need(f, 4);
                                      String[] members = f[2].split(",");
                                      memberModel.clear();
                                      for (int i = 0; i < members.length; i++)       // 서버는 방장을 항상 첫 번째로 보낸다
                                          memberModel.addElement((i + 1) + "번  " + members[i] + (i == 0 ? "  (방장)" : ""));
                                      setRoom("방 " + f[1] + " · " + members.length + "명", f[3].equals("1"));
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
        Protocol.need(f, 8);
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
        Game.Mode mode;
        if (f[7].equals(Protocol.TEAM)) mode = Game.Mode.TEAM;
        else if (f[7].equals(Protocol.FREE)) mode = Game.Mode.SOLO;
        else throw new BadMessageException("START: 알 수 없는 모드 \"" + f[7] + "\"");
        MatchView view;
        try {
            view = new MatchView(net.host(), udpPort, seed, mode, theme, slot, f[5], names, net::send, this::leaveRoom, animate);
        } catch (IOException e) {                                   // UDP 소켓을 열지 못함: 대기실에 남는다
            chatArea.append("! 경기 화면을 열 수 없음: " + e.getMessage() + "\n");
            return;
        }
        if (match != null) match.close();
        match = view;
        chatArea.append("* 경기 시작: " + (slot + 1) + "번 자리, 맵 " + theme + ", " + (mode == Game.Mode.TEAM ? "팀전" : "개인전") + "\n");
        swap(match);
    }

    /** 경기 화면을 정리하고 대기실 화면으로 돌아간다. 서버가 보내는 ROOM_STATE로 참가자 목록이 갱신된다. */
    public void showLobby() {
        if (match != null) { match.close(); match = null; }
        swap(lobbyView);
        inputField.requestFocusInWindow();
    }

    /** 방을 나간다(대기실의 버튼, 경기 화면의 나가기 버튼). 경기 중이면 서버가 내 자리를 탈락 처리한다. */
    public void leaveRoom() {
        net.send(Protocol.ROOM_LEAVE);
        if (match != null) showLobby();
        memberModel.clear();                  // 나간 사람에게는 ROOM_STATE가 오지 않으므로 직접 비운다
        setRoom("방에 들어가 있지 않습니다", false);
        leaveButton.setEnabled(false);
        chatArea.append("* 방에서 나왔습니다\n");
    }

    /** 방 안내문과, 방장에게만 허용되는 조작(시작, 맵·모드 선택)의 활성 상태를 한곳에서 바꾼다. */
    private void setRoom(String text, boolean host) {
        this.host = host;
        roomLabel.setText(text + (host ? " · 내가 방장" : ""));
        startButton.setEnabled(host);
        themeBox.setEnabled(host); modeBox.setEnabled(host);
        leaveButton.setEnabled(true);
        startButton.setToolTipText(host ? null : "방장만 시작할 수 있습니다");
    }

    private void swap(JComponent view) {
        removeAll();
        add(view, BorderLayout.CENTER);
        revalidate(); repaint();
        Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) w.pack();                                    // 대기실 720x440 / 경기 화면 크기에 맞춘다
    }

    void disconnected() {
        if (match != null) showLobby();
        chatArea.append("* 서버 연결이 끊어졌습니다\n");
        inputField.setEnabled(false);
        createButton.setEnabled(false); joinButton.setEnabled(false);
        setRoom("서버와 연결이 끊어졌습니다", false);
        leaveButton.setEnabled(false);
    }

    void build() {
        JPanel root = lobbyView;
        add(lobbyView, BorderLayout.CENTER);
        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        startButton.setEnabled(false); leaveButton.setEnabled(false);
        themeBox.setEnabled(false); modeBox.setEnabled(false);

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
        JPanel bottom = new JPanel(new BorderLayout());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        controls.add(new JLabel("맵")); controls.add(themeBox);
        controls.add(new JLabel("모드")); controls.add(modeBox);
        controls.add(leaveButton); controls.add(startButton);
        bottom.add(roomLabel, BorderLayout.WEST);
        bottom.add(controls, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        root.setPreferredSize(new Dimension(720, 440));

        inputField.addActionListener(e -> {               // Enter 키
            String text = inputField.getText().trim();
            if (!text.isEmpty()) { net.send(Protocol.join(Protocol.CHAT, text)); inputField.setText(""); }
        });
        createButton.addActionListener(e -> {
            String name = JOptionPane.showInputDialog(this, "방 이름", nickname + "의 방");
            if (name != null && !name.trim().isEmpty()) net.send(Protocol.join(Protocol.ROOM_CREATE, name.trim()));
        });
        startButton.addActionListener(e -> net.send(Protocol.join(Protocol.START,
                Game.Theme.values()[themeBox.getSelectedIndex()].name(), MODES[modeBox.getSelectedIndex()])));
        leaveButton.addActionListener(e -> leaveRoom());
        joinButton.addActionListener(e -> {
            String sel = roomList.getSelectedValue();
            if (sel != null) net.send(Protocol.join(Protocol.ROOM_JOIN, sel.split(" ")[0]));
        });
    }
}
