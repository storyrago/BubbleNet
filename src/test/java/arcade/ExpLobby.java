package arcade;

import arcade.client.LobbyPanel;
import arcade.core.Game;
import arcade.net.Protocol;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

/**
 * 13주차 클라이언트 실험. 따로 띄운 서버에 실제 대기실 패널(LobbyPanel) 두 개를 창 없이 붙여 버튼을 코드로 누른다.
 * 사용: java -Djava.awt.headless=true -cp build/classes arcade.ExpLobby <TCP포트> <그림 폴더>
 */
public class ExpLobby {
    static File out;
    static LobbyPanel a, b;

    static void ui(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }
    static void settle(long ms) throws Exception { Thread.sleep(ms); ui(() -> {}); }

    static String row(LobbyPanel p) {
        StringBuilder members = new StringBuilder();
        for (int i = 0; i < p.memberList.getModel().getSize(); i++) members.append(i > 0 ? ", " : "").append(p.memberList.getModel().getElementAt(i).trim());
        return String.format("%-5s 시작 %-3s 맵·모드 %-3s 나가기 %-3s 참가자 [%s]", p.nickname,
                p.startButton.isEnabled() ? "켜짐" : "꺼짐", p.themeBox.isEnabled() ? "켜짐" : "꺼짐", p.leaveButton.isEnabled() ? "켜짐" : "꺼짐", members);
    }
    static void both(String when) throws Exception {
        settle(400);
        ui(() -> { System.out.println("  " + when); System.out.println("    " + row(a)); System.out.println("    " + row(b)); });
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

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        out = new File(args[1]); out.mkdirs();
        ui(() -> { a = new LobbyPanel("alice"); b = new LobbyPanel("bob"); a.animate = b.animate = false; });
        a.net.connect("localhost", port, "alice"); b.net.connect("localhost", port, "bob");
        both("접속 직후 (방에 들어가기 전)");

        System.out.println("[1] 방장에게만 켜지는 조작");
        a.net.send(Protocol.join(Protocol.ROOM_CREATE, "13주차 방")); settle(300);
        String id = a.roomList.getModel().getElementAt(0).split(" ")[0];
        b.net.send(Protocol.join(Protocol.ROOM_JOIN, id));
        both("alice가 방을 만들고 bob이 입장");
        a.net.send(Protocol.join(Protocol.CHAT, "맵은 포레스트, 팀전으로 할게요")); settle(200);
        ui(() -> { a.themeBox.setSelectedIndex(1); a.modeBox.setSelectedIndex(1); a.roomList.setSelectedIndex(0);
                   shot(a, 720, 440, "lobby_host.png"); shot(b, 720, 440, "lobby_guest.png"); });
        ui(() -> b.startButton.doClick()); settle(300);
        ui(() -> System.out.println("  bob이 꺼진 시작 버튼을 doClick() -> bob 경기 화면 " + (b.match == null ? "없음" : "열림") + ", 마지막 채팅 줄 \"" + lastChat(b) + "\""));
        b.net.send(Protocol.START); settle(300);
        ui(() -> System.out.println("  bob이 버튼을 거치지 않고 START를 직접 보냄 -> 마지막 채팅 줄 \"" + lastChat(b) + "\""));
        ui(() -> a.leaveButton.doClick());
        both("alice가 [방 나가기]를 누름 (bob에게 방장 위임)");
        a.net.send(Protocol.join(Protocol.ROOM_JOIN, id));
        both("alice가 다시 입장 (이제 2번)");

        System.out.println("[2] 방장이 고른 맵·모드로 시작");
        ui(() -> { b.themeBox.setSelectedIndex(1); b.modeBox.setSelectedIndex(1); b.startButton.doClick(); });
        settle(600);
        ui(() -> {
            for (LobbyPanel p : new LobbyPanel[]{b, a}) {
                Game g = p.match.game(); StringBuilder teams = new StringBuilder();
                for (Game.Player q : g.players) teams.append(q.name).append("=").append(q.team + 1).append("팀 ");
                System.out.println("    " + p.nickname + ": 자리 " + (p.match.slot + 1) + "번, 맵 " + g.theme + ", 모드 " + g.mode + ", " + teams.toString().trim());
            }
        });
        long end = System.currentTimeMillis() + 6000;
        while (System.currentTimeMillis() < end && a.match.game().state != Game.State.PLAYING) Thread.sleep(20);
        settle(700);
        ui(() -> { render(b, "match_bob.png"); render(a, "match_alice.png"); });

        System.out.println("[3] 경기 중 나가기");
        ui(() -> System.out.println("  경기 화면의 [방 나가기] 버튼: 포커스 가능 " + a.match.leaveButton.isFocusable() + ", JButton이 포커스를 가졌을 때 SPACE에 묶인 동작 \""
                + new JButton().getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0)) + "\""));
        int before = b.match.receiver().received; long t0 = System.nanoTime();
        int aliceSeat = a.match.slot;                                           // 자리는 입장 순서가 아니라 서버가 알려 준 값
        ui(() -> a.match.leaveButton.doClick());
        while (b.match.game().players.get(aliceSeat).life != Game.Life.OUT && System.nanoTime() - t0 < 3_000_000_000L) Thread.sleep(1);
        double ms = (System.nanoTime() - t0) / 1e6;
        settle(1000);
        ui(() -> {
            System.out.printf("  alice가 경기 화면의 [방 나가기]를 누름 -> alice 경기 화면 %s, 참가자 목록 %d명, 마지막 채팅 줄 \"%s\"%n",
                    a.match == null ? "닫힘" : "열림", a.memberList.getModel().getSize(), lastChat(a));
            System.out.printf("  bob 화면에서 alice 캐릭터가 OUT으로 바뀌기까지 %.0f ms, 나간 뒤 1초 남짓 동안 bob이 받은 STATE %d개, 경기 상태 %s%n",
                    ms, b.match.receiver().received - before, b.match.game().state);
            render(b, "match_after_leave.png");
        });
        ui(() -> b.match.leaveButton.doClick());
        both("bob도 나감");

        System.out.println("[4] 사람이 모두 탈락했을 때의 결과 화면");
        b.net.send(Protocol.join(Protocol.ROOM_CREATE, "혼자 방")); settle(300);
        ui(() -> { b.themeBox.setSelectedIndex(2); b.modeBox.setSelectedIndex(0); b.startButton.doClick(); });
        settle(500);
        long start = System.nanoTime();
        while (b.match.game().state != Game.State.PLAYING) Thread.sleep(20);
        ui(() -> { b.match.panel.keys.add(KeyEvent.VK_SPACE); b.match.keysChanged(); });      // 풍선 키를 누른 채로 둔다
        MatchView view = b.match;
        while (!view.game().result.equals("YOU LOSE") && System.nanoTime() - start < 40_000_000_000L) Thread.sleep(10);
        ui(() -> {
            System.out.printf("  경기 화면이 열린 뒤 %.1f초: 결과 문구 \"%s\", 안내문 \"%s\", 나가기 버튼 %s%n", (System.nanoTime() - start) / 1e9,
                    view.game().result, view.panel.notice, view.leaveButton.isEnabled() ? "켜짐" : "꺼짐");
            render(b, "result_out.png");
        });
        settle(LobbyPanel.RESULT_DELAY_MS + 400);
        ui(() -> System.out.println("  " + LobbyPanel.RESULT_DELAY_MS / 1000 + "초 뒤: 경기 화면 " + (b.match == null ? "닫힘" : "열림") + " / " + row(b)));
        a.net.close(); b.net.close();
        System.exit(0);
    }
}
