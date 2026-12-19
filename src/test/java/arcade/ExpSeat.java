package arcade;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/**
 * 14주차 서버 실험. 따로 띄운 서버 프로세스에 소켓만으로 붙는다.
 * 사용: java -cp build/classes arcade.ExpSeat <TCP포트> <섹션 ABCD>
 *   A 닉네임 중복 거절(동시에 같은 닉네임으로 JOIN 포함)   B 방 설정 알림(ROOM_SET)
 *   C 자리 선택(SEAT)과 팀 구성   D 네 명이 같은 방에서 팀전 세 판을 끝까지
 */
public class ExpSeat {
    static int PORT;
    static int seqOf(byte[] d) { return (d[4] & 0xFF) << 24 | (d[5] & 0xFF) << 16 | (d[6] & 0xFF) << 8 | (d[7] & 0xFF); }
    static int life(byte[] d, int s) { return d[217 + 22 * s] & 0xFF; }
    static String mask(String l) { return l.startsWith("START|") ? l.replaceAll("\\|[0-9a-f]{32}\\|", "|(token)|") : l; }

    /** TCP 줄 프로토콜만 쓰는 접속 하나. JOIN은 보내지 않고 만들 수 있다. */
    static class Conn {
        final Socket sock; final PrintWriter out;
        final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
        volatile String[] start;
        Conn() throws IOException {
            sock = new Socket("localhost", PORT);
            out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            Thread t = new Thread(() -> {
                try { for (String l; (l = in.readLine()) != null; ) { if (l.startsWith("START|")) start = l.split("\\|", -1); q.add(l); } }
                catch (IOException ignored) {}
            });
            t.setDaemon(true); t.start();
        }
        Conn(String nick) throws Exception { this(); send("JOIN|" + nick); waitFor("ROOM_LIST", 2000); }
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
        String ask(String line, long ms) throws InterruptedException { q.clear(); send(line); return heard(ms); }
        String heard(long ms) throws InterruptedException {
            List<String> r = new ArrayList<>(); long end = System.currentTimeMillis() + ms;
            for (long left; (left = end - System.currentTimeMillis()) > 0; ) {
                String l = q.poll(left, TimeUnit.MILLISECONDS);
                if (l != null && !l.startsWith("ROOM_LIST")) r.add(mask(l));
            }
            return r.isEmpty() ? "(없음)" : String.join("  /  ", r);
        }
        void close() { try { sock.close(); } catch (IOException ignored) {} }
    }

    /** UDP 수신 기록. server로 HELLO를 1초마다 보낸다. */
    static class Udp implements Closeable {
        final DatagramSocket sock = new DatagramSocket();
        volatile byte[] last; volatile boolean open = true;
        volatile int received, lost, lastSeq, minSize = Integer.MAX_VALUE, maxSize; volatile long lastAt, bytes; volatile double maxGap;
        Udp(int port, String token) throws IOException {
            InetSocketAddress server = new InetSocketAddress("localhost", port);
            byte[] hello = ("HELLO|" + token).getBytes(StandardCharsets.UTF_8);
            Thread h = new Thread(() -> { try { while (open) { sock.send(new DatagramPacket(hello, hello.length, server)); Thread.sleep(1000); } } catch (Exception ignored) {} });
            Thread r = new Thread(() -> {
                byte[] buf = new byte[1400]; DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { while (open) { p.setLength(buf.length); sock.receive(p); long now = System.nanoTime();
                    byte[] copy = Arrays.copyOf(buf, p.getLength()); int seq = seqOf(copy);
                    if (received > 0) { lost += seq - lastSeq - 1; maxGap = Math.max(maxGap, (now - lastAt) / 1e6); }
                    lastSeq = seq; lastAt = now; received++; last = copy;
                    bytes += copy.length; minSize = Math.min(minSize, copy.length); maxSize = Math.max(maxSize, copy.length); } }
                catch (IOException ignored) {}
            });
            h.setDaemon(true); r.setDaemon(true); h.start(); r.start();
        }
        @Override public void close() { open = false; sock.close(); }
    }

    // ---------------------------------------------------------------------------------------------
    static void secA() throws Exception {
        System.out.println("[A] 닉네임 중복 거절 (JOIN)");
        Conn a = new Conn(), b = new Conn();
        System.out.println("  접속 1  JOIN 전에 ROOM_CREATE|방 -> " + a.ask("ROOM_CREATE|방", 250));
        System.out.println("  접속 1  JOIN|alice          -> " + a.ask("JOIN|alice", 250));
        System.out.println("  접속 2  JOIN|alice          -> " + b.ask("JOIN|alice", 250));
        System.out.println("  접속 2  JOIN|Alice          -> " + b.ask("JOIN|Alice", 250));
        System.out.println("  접속 2  JOIN|alice2         -> " + b.ask("JOIN|alice2", 250) + "   (거절된 뒤에도 연결은 유지)");
        System.out.println("  접속 2  JOIN|bob (두 번째)  -> " + b.ask("JOIN|bob", 250));
        a.close(); Thread.sleep(200);
        Conn c = new Conn();
        System.out.println("  접속 1을 끊은 뒤 접속 3  JOIN|alice -> " + c.ask("JOIN|alice", 250));
        b.close(); c.close(); Thread.sleep(200);

        int threads = 8, rounds = 200;
        int[] histogram = new int[threads + 1];
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int r = 0; r < rounds; r++) {
            String nick = "same" + r;
            Conn[] conns = new Conn[threads];
            for (int i = 0; i < threads; i++) conns[i] = new Conn();
            CyclicBarrier gate = new CyclicBarrier(threads);
            List<Future<Boolean>> results = new ArrayList<>();
            for (Conn conn : conns) results.add(pool.submit(() -> {
                gate.await();                                            // 여덟 접속이 같은 순간에 JOIN을 보낸다
                conn.send("JOIN|" + nick);
                String first = conn.q.poll(2, TimeUnit.SECONDS);
                return first != null && first.startsWith("SYS|");
            }));
            int ok = 0; for (Future<Boolean> f : results) if (f.get()) ok++;
            histogram[ok]++;
            for (Conn conn : conns) conn.close();
        }
        pool.shutdown();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i <= threads; i++) if (histogram[i] > 0) sb.append(String.format("받아들여진 접속 %d개인 경우 %d번  ", i, histogram[i]));
        System.out.println("  접속 " + threads + "개가 같은 닉네임으로 동시에 JOIN, " + rounds + "번 반복 -> " + sb.toString().trim());
        Thread.sleep(300);
    }

    static void secB() throws Exception {
        System.out.println("[B] 방 설정 알림 (ROOM_SET)");
        Conn a = new Conn("alice"), b = new Conn("bob"), c = new Conn("carol");
        a.send("ROOM_CREATE|B방"); String id = a.waitFor("ROOM_STATE", 1000).split("\\|")[1];
        a.heard(200); b.q.clear(); b.send("ROOM_JOIN|" + id);
        System.out.println("  bob ROOM_JOIN -> bob: " + b.heard(300));
        b.q.clear();
        System.out.println("  alice ROOM_SET|FOREST|TEAM -> alice: " + a.ask("ROOM_SET|FOREST|TEAM", 300) + "   bob: " + b.heard(100));
        System.out.println("  alice ROOM_SET|FOREST|TEAM (같은 값) -> alice: " + a.ask("ROOM_SET|FOREST|TEAM", 300));
        System.out.println("  bob(방장 아님) ROOM_SET|CANDY|FREE -> " + b.ask("ROOM_SET|CANDY|FREE", 300));
        for (String bad : new String[]{"ROOM_SET|MOON|FREE", "ROOM_SET|FOREST|DUEL", "ROOM_SET|FOREST"})
            System.out.printf("  alice %-22s -> %s%n", bad, a.ask(bad, 250));
        c.q.clear(); c.send("ROOM_JOIN|" + id);
        System.out.println("  carol ROOM_JOIN (설정이 바뀐 뒤에 입장) -> carol: " + c.heard(300));
        a.q.clear(); b.q.clear(); c.q.clear(); a.send("ROOM_LEAVE");
        System.out.println("  alice ROOM_LEAVE (bob이 방장) -> bob: " + b.heard(300));
        b.q.clear(); c.q.clear();
        System.out.println("  bob ROOM_SET|CANDY|TEAM -> carol: " + ask(b, c, "ROOM_SET|CANDY|TEAM"));
        c.q.clear();
        System.out.println("  bob START (인자 없음) -> carol: " + ask(b, c, "START"));
        System.out.println("  경기 중 bob ROOM_SET|VILLAGE|FREE -> " + b.ask("ROOM_SET|VILLAGE|FREE", 300));
        a.close(); b.close(); c.close(); Thread.sleep(300);
    }
    /** from이 보내고 to가 받은 줄. */
    static String ask(Conn from, Conn to, String line) throws InterruptedException { to.q.clear(); from.send(line); return to.heard(300); }

    static void secC() throws Exception {
        System.out.println("[C] 자리 선택 (SEAT)과 팀 구성");
        Conn a = new Conn("alice"), b = new Conn("bob"), c = new Conn("carol"), d = new Conn("dave");
        a.send("ROOM_CREATE|C방"); String id = a.waitFor("ROOM_STATE", 1000).split("\\|")[1];
        b.send("ROOM_JOIN|" + id); b.waitFor("ROOM_SET", 1000);
        c.send("ROOM_JOIN|" + id); c.waitFor("ROOM_SET", 1000);
        a.heard(200); a.q.clear();
        System.out.println("  세 명 입장 뒤 alice가 받은 방 상태: " + a.ask("ROOM_LIST", 1).replace("(없음)", "") + state(a, c, "SEAT|2"));
        System.out.println("  bob SEAT|3 (빈 자리)       -> alice: " + ask(b, a, "SEAT|3"));
        System.out.println("  carol SEAT|0 (alice 자리)  -> carol: " + c.ask("SEAT|0", 250));
        System.out.println("  carol SEAT|1 (bob이 비운 자리) -> alice: " + ask(c, a, "SEAT|1"));
        System.out.println("  carol SEAT|1 (지금 자리)   -> carol: " + c.ask("SEAT|1", 250));
        for (String bad : new String[]{"SEAT|4", "SEAT|-1", "SEAT|x", "SEAT"})
            System.out.printf("  carol %-8s -> %s%n", bad, c.ask(bad, 250));

        // 두 사람이 같은 빈 자리를 동시에 요청한다. dave가 들어와 자리 2를 받은 뒤, bob(3)과 dave(2)가 둘 다 비우고 다시 경쟁하게 만든다
        d.send("ROOM_JOIN|" + id); d.waitFor("ROOM_SET", 1000); Thread.sleep(200);
        a.send("ROOM_LEAVE"); c.send("ROOM_LEAVE"); Thread.sleep(300);          // 자리 0, 1이 빈다. 남은 사람: bob(3), dave(2)
        int rounds = 200, both = 0, none = 0, bobWon = 0;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        for (int r = 0; r < rounds; r++) {
            int target = r % 2;                                                   // 빈 자리 0과 1을 번갈아 노린다
            b.q.clear(); d.q.clear();
            CyclicBarrier gate = new CyclicBarrier(2);
            Future<?> f1 = pool.submit(() -> { gate.await(); b.send("SEAT|" + target); return null; });
            Future<?> f2 = pool.submit(() -> { gate.await(); d.send("SEAT|" + target); return null; });
            f1.get(); f2.get();
            String eb = null, ed = null, st = null;
            for (String l; (l = b.q.poll(150, TimeUnit.MILLISECONDS)) != null; ) { if (l.startsWith("ERR")) eb = l; if (l.startsWith("ROOM_STATE")) st = l; }
            for (String l; (l = d.q.poll(50, TimeUnit.MILLISECONDS)) != null; ) if (l.startsWith("ERR")) ed = l;
            if (eb == null && ed == null) both++; else if (eb != null && ed != null) none++; else if (ed != null) bobWon++;
            // 다음 판을 위해 이긴 사람을 원래 자리로 돌려보낸다
            b.send("SEAT|3"); d.send("SEAT|2"); Thread.sleep(30);
        }
        pool.shutdown();
        System.out.printf("  bob과 dave가 같은 빈 자리를 동시에 SEAT, %d번 반복 -> 한 명만 앉음 %d번 (bob %d, dave %d), 둘 다 앉음 %d번, 둘 다 거절 %d번%n",
                rounds, rounds - both - none, bobWon, rounds - both - none - bobWon, both, none);

        // 팀 구성: bob과 dave를 서로 다른 팀으로(자리 0, 자리 2), alice와 carol이 다시 들어와 남은 자리를 받는다
        Thread.sleep(200); b.send("SEAT|0"); Thread.sleep(100);
        a.send("ROOM_JOIN|" + id); a.waitFor("ROOM_SET", 1000); c.send("ROOM_JOIN|" + id); c.waitFor("ROOM_SET", 1000); Thread.sleep(200);
        b.q.clear(); b.send("ROOM_SET|VILLAGE|TEAM"); b.heard(200);
        d.q.clear();
        System.out.println("  방장 bob START -> dave: " + ask(b, d, "START"));
        System.out.println("  경기 중 dave SEAT|0 -> " + d.ask("SEAT|0", 250).replaceAll("  /  .*", ""));
        a.close(); b.close(); c.close(); d.close(); Thread.sleep(300);
    }
    /** who가 보낸 줄에 대한 응답은 버리고, 지금 방 상태를 한 번 더 받아 보기 위한 도우미: mover가 자리를 옮겼다가 되돌린다. */
    static String state(Conn watcher, Conn mover, String line) throws InterruptedException {
        watcher.q.clear(); mover.send("SEAT|3"); watcher.waitFor("ROOM_STATE", 500);
        watcher.q.clear(); mover.send(line); String s = watcher.waitFor("ROOM_STATE", 500);
        return s;
    }

    static void secD() throws Exception {
        System.out.println("[D] 네 명이 한 방에서 팀전 세 판 (alice·bob 대 carol·dave, 키 입력은 무작위)");
        String[] nicks = {"alice", "carol", "bob", "dave"};                       // 들어오는 순서. 자리는 SEAT으로 다시 정한다
        Conn[] bots = new Conn[4];
        for (int i = 0; i < 4; i++) bots[i] = new Conn(nicks[i]);
        bots[0].send("ROOM_CREATE|D방"); String id = bots[0].waitFor("ROOM_STATE", 1000).split("\\|")[1];
        for (int i = 1; i < 4; i++) { bots[i].send("ROOM_JOIN|" + id); bots[i].waitFor("ROOM_SET", 1000); }
        Thread.sleep(200);
        // 들어온 순서대로면 alice 0, carol 1, bob 2, dave 3. carol과 bob이 자리를 맞바꾼다(빈 자리가 없으므로 한 명이 잠시 나갔다 온다)
        bots[0].q.clear();
        bots[1].send("ROOM_LEAVE"); Thread.sleep(150);                           // 자리 1이 빈다
        bots[2].send("SEAT|1"); Thread.sleep(150);                               // bob: 2 -> 1
        bots[1].send("ROOM_JOIN|" + id); bots[1].waitFor("ROOM_SET", 1000);      // carol: 가장 앞의 빈 자리 2
        Thread.sleep(200);
        String last = null; for (String l; (l = bots[0].q.poll()) != null; ) if (l.startsWith("ROOM_STATE")) last = l;
        System.out.println("  자리 정리 뒤 방 상태: " + last);
        bots[0].send("ROOM_SET|FOREST|TEAM"); Thread.sleep(200);
        Random random = new Random(14);
        for (int round = 1; round <= 3; round++) {
            for (Conn bot : bots) { bot.q.clear(); bot.start = null; }
            bots[0].send("START");
            for (Conn bot : bots) bot.waitFor("START", 2000);
            long t0 = System.nanoTime();
            Udp[] udp = new Udp[4];
            for (int i = 0; i < 4; i++) udp[i] = new Udp(Integer.parseInt(bots[i].start[3]), bots[i].start[5]);
            if (round == 1) System.out.println("  alice가 받은 START: " + mask(String.join("|", bots[0].start)));
            String result = null; int inputs = 0;
            while (result == null && System.nanoTime() - t0 < 200_000_000_000L) {
                for (Conn bot : bots) {
                    bot.send("INPUT|" + (random.nextInt(5) - 1) + "|" + (random.nextInt(6) == 0 ? 1 : 0) + "|" + (random.nextInt(4) == 0 ? 1 : 0));
                    inputs++;
                }
                result = bots[0].waitFor("RESULT", 250);
            }
            double seconds = (System.nanoTime() - t0) / 1e9;
            Thread.sleep(300);
            StringBuilder recv = new StringBuilder(); int lost = 0; double gap = 0;
            int small = udp[0].minSize, large = udp[0].maxSize; double rate = udp[0].bytes / seconds;
            for (int i = 0; i < 4; i++) { recv.append(i > 0 ? "/" : "").append(udp[i].received); lost += udp[i].lost; gap = Math.max(gap, udp[i].maxGap); udp[i].close(); }
            String after = null; for (String l; (l = bots[3].q.poll()) != null; ) if (l.startsWith("ROOM_STATE")) after = l;
            System.out.printf("  %d판: %.1f초 뒤 %s%n", round, seconds, result);
            System.out.printf("       보낸 INPUT %d줄, 네 명이 받은 STATE %s장, 건너뛴 순서 번호 %d개, 가장 긴 간격 %.1fms%n", inputs, recv, lost, gap);
            System.out.printf("       STATE 한 장의 크기 %d~%d바이트, 한 명에게 간 양 초당 %.1fKB%n", small, large, rate / 1024);
            System.out.println("       결과 뒤 dave가 받은 방 상태: " + after);
        }
        for (Conn bot : bots) bot.close();
        Thread.sleep(300);
    }

    public static void main(String[] args) throws Exception {
        PORT = Integer.parseInt(args[0]);
        for (char s : (args.length > 1 ? args[1] : "ABCD").toCharArray()) {
            switch (s) {
                case 'A' -> secA();
                case 'B' -> secB();
                case 'C' -> secC();
                case 'D' -> secD();
                default -> System.out.println("모르는 섹션 " + s);
            }
        }
        System.exit(0);
    }
}
