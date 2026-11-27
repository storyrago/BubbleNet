package arcade;

import arcade.client.*;
import arcade.server.GameServer;
import java.io.IOException;
import javax.swing.SwingUtilities;

/** 11주차 실험(클라이언트): 접속 실패 종류, EDT 멈춤, 형식이 틀린 메시지. 실행: java -Djava.awt.headless=true -cp build/classes arcade.ExpClientEx */
public class ExpClientEx {
    /** EDT가 작업 하나를 받아 실행하기까지 걸린 시간의 최댓값(ms)을 during 동안 20ms 간격으로 잰다. */
    static long edtDelay(long duringMs) throws Exception {
        long worst = 0, end = System.currentTimeMillis() + duringMs;
        while (System.currentTimeMillis() < end) {
            long t = System.nanoTime(); long[] done = new long[1];
            SwingUtilities.invokeAndWait(() -> done[0] = System.nanoTime());
            worst = Math.max(worst, (done[0] - t) / 1_000_000); Thread.sleep(20);
        }
        return worst;
    }

    public static void main(String[] a) throws Exception {
        Thread s = new Thread(() -> GameServer.main(new String[]{"5621"})); s.setDaemon(true); s.start(); Thread.sleep(400);
        System.out.println("[F] 접속 실패 종류별 예외와 안내문 (NetClient.connect, 3초 제한)");
        String[][] cases = {{"localhost", "5999"}, {"no-such-host.invalid", "5555"}, {"10.255.255.1", "5555"}, {"localhost", "5621"}};
        for (String[] c : cases) {
            long t = System.nanoTime(); String r;
            NetClient n = new NetClient(f -> {}, () -> {});
            try { n.connect(c[0], Integer.parseInt(c[1]), "t"); r = "성공"; n.close(); }
            catch (IOException e) { r = e.getClass().getSimpleName() + " -> \"" + NetClient.describe(e) + "\""; }
            System.out.printf("  %-22s %-6s %5d ms  %s%n", c[0], c[1], (System.nanoTime() - t) / 1000000, r);
        }
        System.out.println("[F2] 접속 화면(LoginPanel)에서 버튼을 눌렀을 때");
        for (String[] c : new String[][]{{"localhost", "abc"}, {"localhost", "99999"}, {"localhost", ""}, {"localhost", "5999"}, {"10.255.255.1", "5555"}, {"localhost", "5621"}}) {
            LoginPanel[] box = new LoginPanel[1]; String[] ok = {null};
            SwingUtilities.invokeAndWait(() -> { LoginPanel p = new LoginPanel(null); box[0] = p; p.onConnected = lobby -> { ok[0] = "대기실로 이동"; lobby.net.close(); };
                p.hostField.setText(c[0]); p.portField.setText(c[1]); p.nickField.setText("seo"); });
            long t = System.nanoTime(); long[] ret = new long[1];
            SwingUtilities.invokeAndWait(() -> { box[0].connect(); ret[0] = System.nanoTime(); });
            String first = box[0].status.getText();
            long worst = edtDelay(c[0].startsWith("10.") ? 3300 : 300);
            String fin = ok[0] != null ? ok[0] : box[0].status.getText();
            System.out.printf("  %-13s %-6s connect() 반환 %d ms, 직후 \"%s\", 그 뒤 EDT 지연 최대 %d ms%n      최종 표시: \"%s\", 버튼 %s%n",
                    c[0], c[1], (ret[0] - t) / 1_000_000, first, worst, fin, box[0].connectButton.isEnabled() ? "다시 누를 수 있음" : "비활성");
        }
        System.out.println("[G] 형식이 틀린 메시지를 LobbyPanel.handle이 받으면");
        LobbyPanel lobby = new LobbyPanel("seo");
        java.lang.reflect.Method h = LobbyPanel.class.getDeclaredMethod("handle", String[].class); h.setAccessible(true);
        for (String m : new String[]{"ROOM_LIST|1,연습방,2", "CHAT|cheon|hi", "CHAT|hi", "SYS", "ROOM_STATE|1", "ROOM_LIST|1,방", "ERR|ROOM_JOIN: 숫자가 아님 \"abc\"", "WHAT|x"}) {
            String r;
            try { h.invoke(lobby, (Object) m.split("\\|", -1)); r = "예외 없음"; }
            catch (java.lang.reflect.InvocationTargetException e) { r = "" + e.getCause(); }
            System.out.printf("  %-34s %s%n", m, r);
        }
        System.out.println("  방 목록: " + lobby.roomList.getModel().getSize() + "개 (형식이 틀린 ROOM_LIST를 받은 뒤에도 유지)");
        System.out.println("  채팅창:");
        for (String line : lobby.chatArea.getText().split("\n")) System.out.println("    " + line);
        System.exit(0);
    }
}
