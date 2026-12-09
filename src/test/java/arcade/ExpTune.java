package arcade;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/**
 * 13주차 서버 실험. 따로 띄운 서버 프로세스에 소켓만으로 붙는다.
 * 사용: java -cp build/classes arcade.ExpTune <TCP포트> <섹션 ABCDE> [서버 PID]
 *   A 방장 표시와 위임   B 맵·모드 선택   C 사람 전원 탈락 시 조기 종료
 *   D 서버 프로세스를 150ms 멈췄을 때의 STATE 간격(서버 PID 필요)   E 손실·지연을 만드는 중계기를 거친 수신
 */
public class ExpTune {
    static int PORT;
    static final String[] STATE = {"READY", "PLAYING", "PAUSED", "FINISHED"}, LIFE = {"ACTIVE", "TRAPPED", "OUT"};
    static int seqOf(byte[] d) { return (d[4] & 0xFF) << 24 | (d[5] & 0xFF) << 16 | (d[6] & 0xFF) << 8 | (d[7] & 0xFF); }
    static int px(byte[] d, int s) { return d[212 + 22 * s] & 0xFF; }
    static int life(byte[] d, int s) { return d[217 + 22 * s] & 0xFF; }

    /** TCP 줄 프로토콜만 쓰는 봇. */
    static class Bot {
        final String nick; final Socket sock; final PrintWriter out;
        final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
        volatile String[] start;
        Bot(String nick) throws Exception {
            this.nick = nick;
            sock = new Socket("localhost", PORT);
            out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            Thread t = new Thread(() -> {
                try { for (String l; (l = in.readLine()) != null; ) { if (l.startsWith("START|")) start = l.split("\\|", -1); q.add(l); } }
                catch (IOException ignored) {}
            }, "bot-" + nick);
            t.setDaemon(true); t.start();
            send("JOIN|" + nick); waitFor("ROOM_LIST", 2000);
        }
        void send(String line) { out.println(line); }
        String waitFor(String prefix, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            for (long left; (left = end - System.currentTimeMillis()) > 0; ) {
                String l = q.poll(left, TimeUnit.MILLISECONDS);
                if (l != null && l.startsWith(prefix)) return l;
            }
            return null;
        }
        /** 보낸 뒤 ms 동안 받은 줄 중 방 목록(전원에게 가는 알림)을 뺀 것. */
        String ask(String line, long ms) throws InterruptedException {
            q.clear(); send(line);
            List<String> r = new ArrayList<>(); long end = System.currentTimeMillis() + ms;
            for (long left; (left = end - System.currentTimeMillis()) > 0; ) {
                String l = q.poll(left, TimeUnit.MILLISECONDS);
                if (l != null && !l.startsWith("ROOM_LIST")) r.add(l.startsWith("START|") ? l.replaceAll("\\|[0-9a-f]{32}\\|", "|(token)|") : l);
            }
            return r.isEmpty() ? "(없음)" : String.join("  /  ", r);
        }
        void close() { try { sock.close(); } catch (IOException ignored) {} }
    }

    /** UDP 수신 기록: 도착 시각과 내용. server로 HELLO를 1초마다 보낸다. */
    static class Udp implements Closeable {
        final DatagramSocket sock = new DatagramSocket();
        final List<Long> at = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> seqs = Collections.synchronizedList(new ArrayList<>());
        volatile byte[] last; volatile long lastAt; volatile boolean open = true;
        Udp(int port, String token) throws IOException {
            InetSocketAddress server = new InetSocketAddress("localhost", port);
            byte[] hello = ("HELLO|" + token).getBytes(StandardCharsets.UTF_8);
            Thread h = new Thread(() -> { try { while (open) { sock.send(new DatagramPacket(hello, hello.length, server)); Thread.sleep(1000); } } catch (Exception ignored) {} });
            Thread r = new Thread(() -> {
                byte[] buf = new byte[1400]; DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { while (open) { p.setLength(buf.length); sock.receive(p); long now = System.nanoTime();
                    byte[] copy = Arrays.copyOf(buf, p.getLength()); last = copy; lastAt = now; at.add(now); seqs.add(seqOf(copy)); } }
                catch (IOException ignored) {}
            });
            h.setDaemon(true); r.setDaemon(true); h.start(); r.start();
        }
        byte[] waitState(int state, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (System.currentTimeMillis() < end) { byte[] d = last; if (d != null && (d[11] & 0xFF) == state) return d; Thread.sleep(5); }
            return null;
        }
        @Override public void close() { open = false; sock.close(); }
    }

    static int udpPort(Bot b) { return Integer.parseInt(b.start[3]); }

    // ---------------------------------------------------------------------------------------------
    static void secA() throws Exception {
        System.out.println("[A] 방장 표시와 위임 (ROOM_STATE의 마지막 필드)");
        Bot a = new Bot("alice"), b = new Bot("bob"), c = new Bot("carol");
        String created = a.ask("ROOM_CREATE|A방", 300);
        System.out.println("  alice ROOM_CREATE -> alice: " + created);
        String id = created.replaceAll(".*ROOM_STATE\\|(\\d+)\\|.*", "$1");
        a.q.clear(); b.q.clear(); b.send("ROOM_JOIN|" + id);
        System.out.println("  bob ROOM_JOIN   -> alice: " + a.waitFor("ROOM_STATE", 1000) + "   bob: " + b.waitFor("ROOM_STATE", 1000));
        a.q.clear(); b.q.clear(); c.q.clear(); c.send("ROOM_JOIN|" + id);
        System.out.println("  carol ROOM_JOIN -> alice: " + a.waitFor("ROOM_STATE", 1000) + "   carol: " + c.waitFor("ROOM_STATE", 1000));
        System.out.println("  bob(방장 아님) START -> " + b.ask("START", 300));
        b.q.clear(); c.q.clear(); a.send("ROOM_LEAVE");
        System.out.println("  alice ROOM_LEAVE -> bob: " + b.waitFor("ROOM_STATE", 1000) + "   carol: " + c.waitFor("ROOM_STATE", 1000));
        b.q.clear(); c.q.clear(); b.close();
        System.out.println("  bob 연결 끊김   -> carol: " + c.waitFor("ROOM_STATE", 1000));
        String s = c.ask("START", 400);
        System.out.println("  carol(위임받은 방장) START -> " + s);
        c.close(); a.close(); Thread.sleep(300);
    }

    static void secB() throws Exception {
        System.out.println("[B] 방장의 맵·모드 선택 (START|theme|mode)");
        Bot a = new Bot("alice"), b = new Bot("bob");
        a.send("ROOM_CREATE|B방"); String id = a.waitFor("ROOM_STATE", 1000).split("\\|")[1];
        b.send("ROOM_JOIN|" + id); b.waitFor("ROOM_STATE", 1000); Thread.sleep(200);
        for (String bad : new String[]{"START|MOON|FREE", "START|FOREST|SOLO", "START|FOREST", "START|FOREST|TEAM|1", "START|forest|TEAM"})
            System.out.printf("  보냄 %-22s 응답 %s%n", "\"" + bad + "\"", a.ask(bad, 250));
        b.q.clear();
        System.out.println("  보냄 \"START|FOREST|TEAM\"");
        System.out.println("    alice: " + a.ask("START|FOREST|TEAM", 300));
        System.out.println("    bob:   " + b.waitFor("START", 500).replaceAll("\\|[0-9a-f]{32}\\|", "|(token)|"));
        try (Udp u = new Udp(udpPort(a), a.start[5])) {
            byte[] d = u.waitState(0, 2000);
            System.out.println("    첫 STATE: mode 바이트 " + (d[8] & 0xFF) + " (2 = TEAM), theme 바이트 " + (d[9] & 0xFF) + " (1 = FOREST), 상태 " + STATE[d[11] & 0xFF]);
        }
        a.send("ROOM_LEAVE"); b.send("ROOM_LEAVE"); Thread.sleep(300);
        a.send("ROOM_CREATE|B방2"); a.waitFor("ROOM_STATE", 1000);
        System.out.println("  보냄 \"START\" (인자 없음)   응답 " + a.ask("START", 300));
        a.close(); b.close(); Thread.sleep(300);
    }

    static void secC() throws Exception {
        System.out.println("[C] 사람이 모두 탈락하면 바로 끝나는가 (1인 방, AI 3명. 풍선을 놓고 그 자리에 서 있는다)");
        Bot a = new Bot("solo");
        a.send("ROOM_CREATE|C방"); a.waitFor("ROOM_STATE", 1000);
        a.send("START"); a.waitFor("START", 1000);
        long t0 = System.nanoTime();
        int slot = Integer.parseInt(a.start[4]);
        try (Udp u = new Udp(udpPort(a), a.start[5])) {
            a.send("INPUT|-1|1|0");                                  // 풍선 키를 누른 채로 둔다. 바늘은 쓰지 않는다
            int was = -1; String result = null;
            while (result == null && System.nanoTime() - t0 < 200_000_000_000L) {
                byte[] d = u.last;
                if (d != null && (d[11] & 0xFF) >= 1 && life(d, slot) != was) {
                    was = life(d, slot);
                    System.out.printf("  %5.1f초  내 상태 %-7s 남은 경기 시간 %.1f초%n", (System.nanoTime() - t0) / 1e9, LIFE[was], ((d[13] & 0xFF) << 8 | (d[14] & 0xFF)) / 10.0);
                }
                result = a.q.stream().filter(l -> l.startsWith("RESULT")).findFirst().orElse(null);
                Thread.sleep(5);
            }
            byte[] d = u.last;
            int alive = 0; for (int i = 0; i < 4; i++) if (i != slot && life(d, i) != 2) alive++;
            System.out.printf("  %5.1f초  받은 줄 %s%n", (System.nanoTime() - t0) / 1e9, result);
            System.out.printf("          마지막 STATE: 상태 %s, 남은 경기 시간 %.1f초, 살아 있는 AI %d명%n", STATE[d[11] & 0xFF], ((d[13] & 0xFF) << 8 | (d[14] & 0xFF)) / 10.0, alive);
        }
        System.out.println("  결과 뒤 같은 방에서 다시 START -> " + (a.ask("START", 300).startsWith("START|") ? "성공" : "실패"));
        a.close(); Thread.sleep(300);
    }

    static void secD(long pid) throws Exception {
        System.out.println("[D] 경기 중에 서버 프로세스를 150ms 멈췄다 다시 돌린다 (kill -STOP / -CONT), 5회");
        Bot a = new Bot("pause");
        a.send("ROOM_CREATE|D방"); a.waitFor("ROOM_STATE", 1000);
        a.send("START"); a.waitFor("START", 1000);
        try (Udp u = new Udp(udpPort(a), a.start[5])) {
            u.waitState(1, 6000); Thread.sleep(1000);
            int bursts = 0;
            for (int n = 1; n <= 5; n++) {
                int from = u.at.size();
                new ProcessBuilder("kill", "-STOP", String.valueOf(pid)).start().waitFor();
                Thread.sleep(150);
                new ProcessBuilder("kill", "-CONT", String.valueOf(pid)).start().waitFor();
                Thread.sleep(1200);
                StringBuilder sb = new StringBuilder(); int close = 0;
                synchronized (u.at) {
                    int i = from; double gap = 0;
                    for (int k = from; k < u.at.size(); k++) { double g = (u.at.get(k) - u.at.get(k - 1)) / 1e6; if (g > gap) { gap = g; i = k; } }
                    for (int k = i; k < Math.min(i + 7, u.at.size()); k++) {
                        double g = (u.at.get(k) - u.at.get(k - 1)) / 1e6;
                        sb.append(String.format("%.1f ", g)); if (k > i && g < 5) close++;
                    }
                }
                bursts += close;
                System.out.printf("  %d회: 멈춘 뒤 STATE 간격(ms) %s-> 5ms 안에 붙어서 온 것 %d장%n", n, sb, close);
            }
            int lost = 0; synchronized (u.seqs) { for (int k = 1; k < u.seqs.size(); k++) lost += u.seqs.get(k) - u.seqs.get(k - 1) - 1; }
            System.out.printf("  합계: 붙어서 온 STATE %d장, 받은 STATE %d장, 건너뛴 순서 번호 %d개%n", bursts, u.at.size(), lost);
        }
        a.close(); Thread.sleep(300);
    }

    /** 클라이언트와 서버 사이에 끼어 서버 -> 클라이언트 방향의 데이터그램을 일부 버리고 늦춘다. */
    static class Relay implements Closeable {
        final DatagramSocket sock = new DatagramSocket();
        final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        final Random random = new Random(13);
        volatile SocketAddress client; volatile boolean open = true;
        int forwarded, droppedCount;
        Relay(int serverPort, double loss, int delayMs, int jitterMs) throws IOException {
            InetSocketAddress server = new InetSocketAddress(InetAddress.getLoopbackAddress(), serverPort);
            Thread t = new Thread(() -> {
                byte[] buf = new byte[1500]; DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { while (open) {
                    p.setLength(buf.length); sock.receive(p);
                    byte[] copy = Arrays.copyOf(buf, p.getLength());
                    if (!p.getSocketAddress().equals(server)) {                       // 클라이언트 -> 서버: 그대로
                        client = p.getSocketAddress(); sock.send(new DatagramPacket(copy, copy.length, server)); continue;
                    }
                    SocketAddress to = client; if (to == null) continue;
                    if (random.nextDouble() < loss) { droppedCount++; continue; }     // 서버 -> 클라이언트: 손실
                    forwarded++;
                    int wait = delayMs + (jitterMs > 0 ? random.nextInt(jitterMs + 1) : 0);
                    if (wait == 0) sock.send(new DatagramPacket(copy, copy.length, to));
                    else timer.schedule(() -> { try { sock.send(new DatagramPacket(copy, copy.length, to)); } catch (IOException ignored) {} }, wait, TimeUnit.MILLISECONDS);
                } } catch (IOException ignored) {}
            }, "relay");
            t.setDaemon(true); t.start();
        }
        int port() { return sock.getLocalPort(); }
        @Override public void close() { open = false; timer.shutdownNow(); sock.close(); }
    }

    static void secE() throws Exception {
        System.out.println("[E] 손실과 지연을 만드는 중계기를 거쳐 받기 (대전 화면과 같은 수신 스레드 Spectate.Receiver 사용, 조건마다 8초)");
        System.out.println("  조건(손실, 지연)        보냄  받음  버려짐  건너뜀  늦게 와서 버림  최대 간격   입력 반영 평균/최대");
        int[][] cases = {{0, 0, 0}, {5, 0, 0}, {20, 0, 0}, {0, 40, 0}, {5, 40, 60}};
        for (int[] c : cases) {
            Bot a = new Bot("relay");
            a.send("ROOM_CREATE|E방"); a.waitFor("ROOM_STATE", 1000);
            a.send("START"); a.waitFor("START", 1000);
            int slot = Integer.parseInt(a.start[4]);
            try (Relay relay = new Relay(udpPort(a), c[0] / 100.0, c[1], c[2])) {
                List<Long> at = Collections.synchronizedList(new ArrayList<>());
                byte[][] last = new byte[1][];
                Spectate.Receiver r = new Spectate.Receiver("localhost", relay.port(), a.start[5],
                        d -> { at.add(System.nanoTime()); last[0] = d; }, s -> {});
                r.start();
                long end = System.currentTimeMillis() + 5000;
                while (System.currentTimeMillis() < end && (last[0] == null || (last[0][11] & 0xFF) != 1)) Thread.sleep(5);
                int f0 = relay.forwarded, d0 = relay.droppedCount, r0 = r.received, l0 = r.lost, o0 = r.outOfOrder, i0 = at.size();
                // 시작 자리와 옆 칸 사이를 오가며 INPUT을 보낸 시각부터 위치가 바뀐 STATE를 받을 때까지를 잰다
                Random phase = new Random(c[0] * 1000 + c[1]);
                List<Double> lat = new ArrayList<>(); int dir = slot == 0 || slot == 3 ? 2 : 1;
                long until = System.currentTimeMillis() + 8000;
                while (System.currentTimeMillis() < until) {
                    int x = px(last[0], slot); long sent = System.nanoTime();
                    a.send("INPUT|" + dir + "|0|0");
                    while (px(last[0], slot) == x && System.nanoTime() - sent < 700_000_000L) Thread.sleep(1);
                    if (px(last[0], slot) != x) lat.add((System.nanoTime() - sent) / 1e6);
                    a.send("INPUT|-1|0|0"); Thread.sleep(430 + phase.nextInt(50)); dir = 3 - dir;   // 전송 주기(50ms)와 박자가 맞지 않게 한다
                }
                double max = 0; synchronized (at) { for (int k = i0 + 1; k < at.size(); k++) max = Math.max(max, (at.get(k) - at.get(k - 1)) / 1e6); }
                double avg = lat.stream().mapToDouble(v -> v).average().orElse(0), worst = lat.stream().mapToDouble(v -> v).max().orElse(0);
                System.out.printf("  손실 %2d%%, 지연 %2d~%3dms  %4d  %4d  %5d  %5d  %8d       %6.1f ms   %5.1f / %5.1f ms (%d회)%n",
                        c[0], c[1], c[1] + c[2], relay.forwarded - f0 + relay.droppedCount - d0, r.received - r0, relay.droppedCount - d0, r.lost - l0, r.outOfOrder - o0, max, avg, worst, lat.size());
                r.close();
            }
            a.close(); Thread.sleep(300);
        }
    }

    public static void main(String[] args) throws Exception {
        PORT = Integer.parseInt(args[0]);
        String sections = args.length > 1 ? args[1] : "ABCE";
        for (char s : sections.toCharArray()) {
            switch (s) {
                case 'A' -> secA();
                case 'B' -> secB();
                case 'C' -> secC();
                case 'D' -> secD(Long.parseLong(args[2]));
                case 'E' -> secE();
                default -> System.out.println("모르는 섹션 " + s);
            }
        }
        System.exit(0);
    }
}
