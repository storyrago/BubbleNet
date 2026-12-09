package arcade;

import arcade.core.Game;
import arcade.core.StateCodec;
import arcade.server.UdpStateServer;
import java.io.File;
import java.util.*;
import javax.swing.SwingUtilities;

/** 11주차 실험(클라이언트): 상태를 20Hz로 받아 60Hz로 그릴 때의 오차, UDP 도착 간격, 서버 무응답 감지.
 *  실행: java -Djava.awt.headless=true -cp build/classes arcade.ExpMirror [그림 저장 폴더] */
public class ExpMirror {
    static double[] compare(int every, boolean advance, Set<Integer> dropped) throws Exception {
        Game server = new Game(7, Game.Mode.SOLO, Game.Theme.VILLAGE, 0); Random in = new Random(7);
        Game mirror = null; double sum = 0, max = 0; int n = 0, big = 0, seq = 0;
        for (int tick = 1; tick <= 3600 && server.state != Game.State.FINISHED; tick++) {
            Game.Player me = server.players.get(0); if (in.nextInt(90) == 0) server.place(me); server.move(me, in.nextInt(4));
            server.update(1.0 / 60);
            if (tick % every == 0) { byte[] d = StateCodec.encode(server, ++seq); if (!dropped.contains(seq) || mirror == null) mirror = StateCodec.decode(d, d.length, mirror); }
            else if (mirror != null && advance) Spectate.advance(mirror, 1.0 / 60);
            if (mirror == null || server.state != Game.State.PLAYING) continue;
            for (int i = 0; i < 4; i++) {
                Game.Player p = server.players.get(i), q = mirror.players.get(i);
                if (p.life == Game.Life.OUT) continue;
                double e = Math.hypot(p.renderX() - q.renderX(), p.renderY() - q.renderY()) * 40;   // 한 칸 = 40픽셀
                sum += e; max = Math.max(max, e); n++; if (e >= 4) big++;
            }
        }
        return new double[]{sum / n, max, big * 100.0 / n};
    }

    public static void main(String[] a) throws Exception {
        System.out.println("[H] 서버 60Hz 진행, 상태는 N틱마다 수신. 화면에 그려질 캐릭터 위치와 서버의 실제 위치 차이(픽셀)");
        Set<Integer> none = new HashSet<>(), loss = new HashSet<>(); Random r = new Random(1); for (int i = 0; i < 120; i++) loss.add(r.nextInt(1200));
        Object[][] rows = {{1, false, none, "60Hz 수신(기준)"}, {3, false, none, "20Hz 수신, 그대로 그림"}, {3, true, none, "20Hz 수신 + 시간 값 자체 진행"},
                {6, false, none, "10Hz 수신, 그대로 그림"}, {6, true, none, "10Hz 수신 + 시간 값 자체 진행"}, {3, true, loss, "20Hz + 자체 진행, 패킷 약 10% 손실"}};
        for (Object[] row : rows) {
            double[] e = compare((Integer) row[0], (Boolean) row[1], (Set<Integer>) row[2]);
            System.out.printf("  %-34s 평균 %5.2f  최대 %5.1f  4픽셀 이상 어긋난 프레임 %5.2f%%%n", row[3], e[0], e[1], e[2]);
        }

        System.out.println("[I] 실제 UDP 소켓으로 5초 수신 (서버 20Hz, 같은 PC)");
        UdpStateServer server = new UdpStateServer(5631, 7, 3);
        Thread st = new Thread(() -> server.run(0)); st.setDaemon(true); st.start();
        List<Long> times = Collections.synchronizedList(new ArrayList<>()); List<String> status = Collections.synchronizedList(new ArrayList<>());
        byte[][] latest = new byte[1][];
        long start = System.nanoTime();
        Spectate.Receiver rx = new Spectate.Receiver("localhost", 5631, d -> { times.add(System.nanoTime()); latest[0] = d; },
                t -> status.add(String.format("%.1f초: %s", (System.nanoTime() - start) / 1e9, t)));
        rx.start(); Thread.sleep(5000);
        double min = 1e9, max = 0, sum = 0; for (int i = 1; i < times.size(); i++) { double d = (times.get(i) - times.get(i - 1)) / 1e6; min = Math.min(min, d); max = Math.max(max, d); sum += d; }
        System.out.printf("  받은 패킷 %d개 (손실 %d, 순서 뒤바뀜 %d, 형식 오류 %d), 패킷 크기 %d바이트%n", rx.received, rx.lost, rx.outOfOrder, rx.bad, latest[0].length);
        System.out.printf("  도착 간격 평균 %.1f ms, 최소 %.1f ms, 최대 %.1f ms (보내는 간격 50 ms)%n", sum / (times.size() - 1), min, max);
        if (a.length > 0) {
            Main.Panel panel = new Main.Panel(false); panel.remote = true; byte[] d = latest[0];
            SwingUtilities.invokeAndWait(() -> { Spectate.apply(panel, d); panel.matchClock = 5; panel.setSize(800, 600); });
            File out = new File(a[0], "spectate.png"); out.getParentFile().mkdirs(); panel.render(out);
            System.out.println("  받은 상태로 그린 화면 저장: " + out.getPath());
        }
        System.out.println("[J] 수신 중에 서버를 종료");
        int before = rx.received; server.close(); long closed = System.nanoTime(); Thread.sleep(2600);
        System.out.printf("  서버 종료 시각 %.1f초, 이후 받은 패킷 %d개%n", (closed - start) / 1e9, rx.received - before);
        for (String s : status) System.out.println("  상태 표시 <- " + s);
        System.out.println("[K] 서버를 같은 포트로 다시 실행");
        UdpStateServer again = new UdpStateServer(5631, 8, 3);
        Thread st2 = new Thread(() -> again.run(0)); st2.setDaemon(true); st2.start(); status.clear(); before = rx.received; Thread.sleep(1500);
        System.out.println("  다시 받은 패킷 " + (rx.received - before) + "개, 버린 옛 번호 패킷 " + rx.outOfOrder + "개");
        for (String s : status) System.out.println("  상태 표시 <- " + s);
        rx.close(); again.close();
        System.out.println("[L] 수신 버퍼를 64바이트로 줄인 수신 스레드");
        UdpStateServer third = new UdpStateServer(5632, 7, 3); Thread st3 = new Thread(() -> third.run(0)); st3.setDaemon(true); st3.start();
        List<String> s2 = Collections.synchronizedList(new ArrayList<>());
        Spectate.Receiver tiny = new Spectate.Receiver("localhost", 5632, 64, d -> {}, s2::add); tiny.start(); Thread.sleep(600);
        System.out.println("  정상 수신 " + tiny.received + "개, 버린 패킷 " + tiny.bad + "개, 첫 안내: " + (s2.isEmpty() ? "-" : s2.get(0)));
        tiny.close(); third.close();
        System.exit(0);
    }
}
