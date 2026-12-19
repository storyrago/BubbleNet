package arcade;

import arcade.client.LobbyPanel;
import arcade.client.LoginPanel;
import arcade.core.Game;
import arcade.net.Protocol;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 14주차 클라이언트 실험. 따로 띄운 서버에 실제 접속 화면(LoginPanel)과 대기실 패널(LobbyPanel)을 창 없이 붙여 버튼을 코드로 누른다.
 * 사용: java -Djava.awt.headless=true -cp build/classes arcade.ExpRoomUi <TCP포트> <그림 폴더>
 */
public class ExpRoomUi {
    static File out;
    static LobbyPanel a, b;
    static final AtomicInteger roomSetSent = new AtomicInteger();   // 클라이언트가 보낸 ROOM_SET 줄 수(NetClient의 송신 기록에서 센다)
    static PrintStream console;

    static void ui(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }
    static void settle(long ms) throws Exception { Thread.sleep(ms); ui(() -> {}); }

    static String seats(LobbyPanel p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.memberList.getModel().getSize(); i++) sb.append(i > 0 ? " | " : "").append(p.memberList.getModel().getElementAt(i).trim().replaceAll("  +", " "));
        return sb.toString();
    }
    static String setting(LobbyPanel p) {
        return String.format("맵 %s, 모드 %s (목록 %s)", p.themeBox.getSelectedItem(), p.modeBox.getSelectedIndex() == 1 ? "팀전" : "개인전", p.themeBox.isEnabled() ? "켜짐" : "꺼짐");
    }
    static String lastChat(LobbyPanel p) { String[] l = p.chatArea.getText().trim().split("\n"); return l[l.length - 1]; }

    static void shot(JComponent c, int w, int h, String name) {
        c.setSize(w, h); layout(c);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        c.print(g); g.dispose();
        try { ImageIO.write(img, "png", new File(out, name)); } catch (IOException e) { throw new RuntimeException(e); }
    }
    static void layout(Component c) {
        c.doLayout();
        if (c instanceof Container) for (Component k : ((Container) c).getComponents()) layout(k);
        c.validate();
    }
    static void render(LobbyPanel p, String name) { try { p.match.render(new File(out, name)); } catch (IOException e) { throw new RuntimeException(e); } }

    /** 접속 화면에 닉네임을 넣고 [접속]을 누른 뒤, 대기실이 열리거나 안내문이 바뀔 때까지 기다린다. */
    static LobbyPanel login(LoginPanel login, String nick) throws Exception {
        LobbyPanel[] opened = new LobbyPanel[1];
        ui(() -> { login.onConnected = lobby -> opened[0] = lobby; login.nickField.setText(nick); login.connectButton.doClick(); });
        long end = System.currentTimeMillis() + 4000;
        while (System.currentTimeMillis() < end) {
            settle(30);
            boolean[] done = new boolean[1];
            ui(() -> done[0] = opened[0] != null || login.connectButton.isEnabled());
            if (done[0]) break;
        }
        ui(() -> console.printf("  닉네임 \"%s\"로 [접속] -> 대기실 %s, 안내문 \"%s\", 접속 버튼 %s%n", nick,
                opened[0] != null ? "열림" : "열리지 않음", login.status.getText().trim(), login.connectButton.isEnabled() ? "켜짐" : "꺼짐"));
        return opened[0];
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        out = new File(args[1]); out.mkdirs();
        console = System.out;
        System.setOut(new PrintStream(new java.io.OutputStream() {              // NetClient의 송수신 기록은 화면에 내지 않고 ROOM_SET 송신만 센다
            final java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
            @Override public synchronized void write(int c) {
                if (c != '\n') { line.write(c); return; }
                if (new String(line.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).contains("송신: ROOM_SET")) roomSetSent.incrementAndGet();
                line.reset();
            }
        }, true, "UTF-8"));

        console.println("[1] 접속 화면: 이미 쓰는 닉네임");
        LoginPanel first = new LoginPanel(null), second = new LoginPanel(null);
        ui(() -> { first.portField.setText(String.valueOf(port)); second.portField.setText(String.valueOf(port)); });
        a = login(first, "alice");
        ui(() -> a.animate = false);
        LobbyPanel rejected = login(second, "alice");
        ui(() -> shot(second, 420, 200, "login_rejected.png"));
        if (rejected != null) {                                                 // JOIN의 응답을 기다리지 않는 클라이언트로 실행했을 때만 여기로 온다
            settle(300);
            ui(() -> console.println("    열린 대기실의 마지막 채팅 줄 \"" + lastChat(rejected) + "\""));
            rejected.net.send(Protocol.join(Protocol.ROOM_CREATE, "방")); settle(300);
            ui(() -> console.println("    그 대기실에서 [방 만들기] -> 마지막 채팅 줄 \"" + lastChat(rejected) + "\", 방 목록 " + rejected.roomList.getModel().getSize() + "개"));
            System.exit(0);
        }
        b = login(second, "bob");
        ui(() -> b.animate = false);
        settle(300);

        console.println("[2] 방장이 고른 맵·모드가 참가자의 대기실에 보이는가");
        a.net.send(Protocol.join(Protocol.ROOM_CREATE, "14주차 방")); settle(300);
        String id = a.roomList.getModel().getElementAt(0).split(" ")[0];
        b.net.send(Protocol.join(Protocol.ROOM_JOIN, id)); settle(400);
        ui(() -> { console.println("  bob 입장 직후          alice: " + setting(a) + "   bob: " + setting(b)); });
        int before = roomSetSent.get();
        ui(() -> a.themeBox.setSelectedIndex(1)); settle(300);
        ui(() -> console.println("  alice가 맵을 포레스트로  alice: " + setting(a) + "   bob: " + setting(b)));
        ui(() -> a.modeBox.setSelectedIndex(1)); settle(300);
        ui(() -> console.println("  alice가 모드를 팀전으로  alice: " + setting(a) + "   bob: " + setting(b)));
        ui(() -> console.println("  bob의 마지막 채팅 줄 \"" + lastChat(b) + "\""));
        console.println("  alice가 목록을 2번 바꾸는 동안 두 클라이언트가 보낸 ROOM_SET " + (roomSetSent.get() - before) + "줄");
        ui(() -> b.themeBox.setSelectedIndex(2)); settle(300);                   // 꺼진 목록이라 사람은 못 바꾸지만 코드로 바꿔 본다
        ui(() -> console.println("  bob(참가자)의 목록을 코드로 캔디로 바꿈 -> alice: " + setting(a) + "   (서버로 나간 ROOM_SET 없음)"));
        a.net.send(Protocol.join(Protocol.ROOM_SET, "FOREST", "TEAM")); settle(200);
        b.net.send(Protocol.join(Protocol.ROOM_LEAVE)); settle(200); b.net.send(Protocol.join(Protocol.ROOM_JOIN, id)); settle(400);
        ui(() -> console.println("  bob이 나갔다가 다시 입장  bob: " + setting(b)));

        console.println("[3] 자리 옮기기");
        ui(() -> { console.println("  처음        alice 화면: " + seats(a)); console.println("              bob 화면:   " + seats(b)); });
        ui(() -> { b.memberList.setSelectedIndex(0); console.println("  bob이 1번(alice가 있는 자리)을 고름 -> 이동 버튼 " + (b.seatButton.isEnabled() ? "켜짐" : "꺼짐")); });
        ui(() -> { b.memberList.setSelectedIndex(2); console.println("  bob이 3번(빈 자리)을 고름           -> 이동 버튼 " + (b.seatButton.isEnabled() ? "켜짐" : "꺼짐")); });
        ui(() -> { a.roomList.setSelectedIndex(0); shot(b, 720, 440, "lobby_guest_before.png"); });
        ui(() -> b.seatButton.doClick()); settle(400);
        ui(() -> { console.println("  bob이 [선택한 자리로 이동]을 누름"); console.println("              alice 화면: " + seats(a)); console.println("              bob 화면:   " + seats(b)); });
        b.moveSeat(0); settle(300);
        ui(() -> console.println("  bob이 버튼을 거치지 않고 SEAT|0을 직접 보냄 -> 마지막 채팅 줄 \"" + lastChat(b) + "\""));
        a.net.send(Protocol.join(Protocol.CHAT, "bob은 3번으로 가서 상대 팀 해 줘")); settle(200);
        ui(() -> { a.memberList.clearSelection(); b.memberList.clearSelection(); shot(a, 720, 440, "lobby_host.png"); shot(b, 720, 440, "lobby_guest.png"); });

        console.println("[4] 고른 자리대로 팀이 나뉘는가");
        ui(() -> a.startButton.doClick()); settle(600);
        ui(() -> {
            for (LobbyPanel p : new LobbyPanel[]{a, b}) {
                Game g = p.match.game(); StringBuilder teams = new StringBuilder();
                for (Game.Player q : g.players) teams.append(q.name).append("=").append(q.team + 1).append("팀 ");
                console.println("    " + p.nickname + ": 자리 " + (p.match.slot + 1) + "번, 맵 " + g.theme + ", 모드 " + g.mode + ", " + teams.toString().trim());
            }
        });
        long end = System.currentTimeMillis() + 6000;
        while (System.currentTimeMillis() < end && a.match.game().state != Game.State.PLAYING) Thread.sleep(20);
        settle(400);
        ui(() -> { render(a, "match_alice.png"); render(b, "match_bob.png"); });
        ui(() -> { a.match.leaveButton.doClick(); b.match.leaveButton.doClick(); });
        settle(300);
        ui(() -> console.println("  두 사람이 방을 나간 뒤   alice 화면 참가자 " + a.memberList.getModel().getSize() + "줄, 이동 버튼 " + (a.seatButton.isEnabled() ? "켜짐" : "꺼짐")));
        a.net.close(); b.net.close();
        System.exit(0);
    }
}
