package arcade;

import arcade.core.Game;
import arcade.core.StateCodec;
import arcade.server.GameServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 12주차 실험(서버): 창 없이 원시 소켓만 쓰는 봇으로 대전을 끝까지 돌려 본다.
 * 같은 JVM에서 GameServer를 데몬 스레드로 띄우고 TCP(START/INPUT/RESULT)와 UDP(HELLO/STATE)를 검사한다.
 * 실행: java -Djava.awt.headless=true -cp build/classes arcade.ExpMatch
 */
public class ExpMatch {
    static final int PORT = 5701;
    static final long MATCH_WAIT = 200_000;                       // 3분 경기 + 카운트다운 3초 + 여유
    static final List<String> uncaught = Collections.synchronizedList(new ArrayList<>());
    static final List<String> serverLog = Collections.synchronizedList(new ArrayList<>());
    static final PrintStream real = System.out;

    // ---- STATE 바이트에서 바로 읽기 (StateCodec.encode 배치: 머리말 13 + 시간 4 + 칸 195 = 플레이어는 212부터 22바이트씩) ----
    static int seqOf(byte[] d) { return (d[4] & 0xFF) << 24 | (d[5] & 0xFF) << 16 | (d[6] & 0xFF) << 8 | (d[7] & 0xFF); }
    static int stateOf(byte[] d) { return d[11] & 0xFF; }          // 0 READY 1 PLAYING 2 PAUSED 3 FINISHED
    static int countOf(byte[] d) { return d[12] & 0xFF; }
    static int px(byte[] d, int s) { return d[212 + 22 * s] & 0xFF; }
    static int py(byte[] d, int s) { return d[213 + 22 * s] & 0xFF; }
    static int life(byte[] d, int s) { return d[217 + 22 * s] & 0xFF; } // 0 ACTIVE 1 TRAPPED 2 OUT
    static boolean floor(byte[] d, int x, int y) { return x >= 0 && y >= 0 && x < Game.COLS && y < Game.ROWS && (d[17 + y * Game.COLS + x] & 3) == 0; }
    static List<int[]> bombs(byte[] d) {
        List<int[]> r = new ArrayList<>(); int o = 212 + 22 * countOf(d), n = d[o] & 0xFF;
        for (int i = 0; i < n; i++) r.add(new int[]{d[o + 1 + 6 * i] & 0xFF, d[o + 2 + 6 * i] & 0xFF, d[o + 3 + 6 * i] & 0xFF});
        return r;
    }
    static final String[] STATE = {"READY", "PLAYING", "PAUSED", "FINISHED"}, LIFE = {"ACTIVE", "TRAPPED", "OUT"};

    /** 섹션마다 출력을 모아 두었다가 순서대로 찍는다(동시에 도는 섹션끼리 줄이 섞이지 않게). */
    static class Out {
        final StringBuilder sb = new StringBuilder();
        synchronized void p(String fmt, Object... args) { sb.append(String.format(fmt, args)).append('\n'); }
    }

    /** 헤드리스 봇: TCP 줄 프로토콜 + UDP HELLO/STATE. */
    static class Bot {
        final String nick; final Socket sock; final PrintWriter out;
        final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
        volatile boolean eof; volatile String ioErr;
        volatile String startLine, resultLine; volatile int slot = -1, udpPort; volatile String token;
        DatagramSocket udp; volatile boolean hello, closed;
        // STATE 통계
        int packets, lost, reorder, lastSeq = -1, minSize = 9999, maxSize, gaps; long sumSize, lastNs, sumGap, minGap = Long.MAX_VALUE, maxGap;
        volatile byte[] last; volatile long lastAt, firstAt, helloAt;
        volatile int inputs;

        Bot(String nick) throws IOException, InterruptedException {
            this.nick = nick;
            sock = new Socket("localhost", PORT);
            out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            Thread t = new Thread(() -> {
                try {
                    String line;
                    while ((line = in.readLine()) != null) {
                        if (line.startsWith("START|")) {
                            String[] f = line.split("\\|", -1);
                            try { udpPort = Integer.parseInt(f[3]); slot = Integer.parseInt(f[4]); token = f[5]; } catch (Exception e) { }
                            startLine = line; resultLine = null;
                        } else if (line.startsWith("RESULT|")) resultLine = line;
                        q.add(line);
                    }
                    eof = true;
                } catch (IOException e) { ioErr = e.toString(); eof = true; }
            }, "bot-" + nick);
            t.setDaemon(true); t.start();
            send("JOIN|" + nick); waitFor("ROOM_LIST", 2000);
        }

        void send(String line) { out.println(line); }
        void input(int dir, int bomb, int needle) { send("INPUT|" + dir + "|" + bomb + "|" + needle); inputs++; }

        /** prefix로 시작하는 줄이 올 때까지 기다린다. 그 사이의 다른 줄은 버린다. */
        String waitFor(String prefix, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (true) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return null;
                String l = q.poll(left, TimeUnit.MILLISECONDS);
                if (l == null) return null;
                if (l.startsWith(prefix)) return l;
            }
        }
        /** ms 동안 받은 줄을 모두 돌려준다. */
        List<String> drain(long ms) throws InterruptedException {
            List<String> r = new ArrayList<>(); long end = System.currentTimeMillis() + ms;
            for (long left; (left = end - System.currentTimeMillis()) > 0; ) { String l = q.poll(left, TimeUnit.MILLISECONDS); if (l != null) r.add(l); }
            return r;
        }
        void clear() { q.clear(); }
        /** ROOM_LIST를 보내 응답이 오면 연결 유지. */
        String alive() throws InterruptedException {
            if (eof) return "끊김(" + (ioErr == null ? "readLine null" : ioErr) + ")";
            send("ROOM_LIST");
            if (waitFor("ROOM_LIST", 1500) != null) return "연결 유지";
            return eof ? "끊김(" + (ioErr == null ? "readLine null" : ioErr) + ")" : "응답 없음";
        }

        void udpOn() throws IOException {
            if (udp == null) {
                udp = new DatagramSocket();
                Thread rx = new Thread(this::receive, "udp-rx-" + nick); rx.setDaemon(true); rx.start();
                Thread hb = new Thread(() -> {
                    while (!closed) {
                        try { Thread.sleep(1000); if (hello) sendHello(); } catch (Exception e) { }
                    }
                }, "udp-hello-" + nick);
                hb.setDaemon(true); hb.start();
            }
            resetStats(); hello = true; helloAt = System.nanoTime(); sendHello();
        }
        void sendHello() throws IOException {
            byte[] b = ("HELLO|" + token).getBytes(StandardCharsets.UTF_8);
            udp.send(new DatagramPacket(b, b.length, new InetSocketAddress("127.0.0.1", udpPort)));
        }
        void receive() {
            byte[] buf = new byte[StateCodec.MAX_PACKET]; DatagramPacket p = new DatagramPacket(buf, buf.length);
            while (!closed) {
                try {
                    p.setLength(buf.length); udp.receive(p);
                    long now = System.nanoTime(); int len = p.getLength();
                    int seq;
                    try { seq = StateCodec.seq(buf, len); } catch (Exception e) { continue; }
                    synchronized (this) {
                        packets++; sumSize += len; minSize = Math.min(minSize, len); maxSize = Math.max(maxSize, len);
                        if (lastNs != 0) { long g = now - lastNs; sumGap += g; gaps++; minGap = Math.min(minGap, g); maxGap = Math.max(maxGap, g); }
                        lastNs = now;
                        if (lastSeq >= 0) { if (seq > lastSeq + 1) lost += seq - lastSeq - 1; else if (seq <= lastSeq) reorder++; }
                        lastSeq = Math.max(lastSeq, seq);
                    }
                    if (firstAt == 0) firstAt = now;
                    last = Arrays.copyOf(buf, len); lastAt = now;
                } catch (IOException e) { if (closed) return; }
            }
        }
        synchronized void resetStats() {
            packets = lost = reorder = gaps = maxSize = 0; lastSeq = -1; minSize = 9999; sumSize = lastNs = sumGap = maxGap = 0; minGap = Long.MAX_VALUE;
            last = null; firstAt = 0;
        }
        synchronized String stats() {
            if (packets == 0) return "패킷 0개";
            return String.format("패킷 %d개, 손실(seq 건너뜀) %d, 순서 뒤바뀜 %d, 간격 평균 %.1f / 최소 %.1f / 최대 %.1f ms, 크기 %d~%d (평균 %.1f) 바이트",
                    packets, lost, reorder, gaps == 0 ? 0 : sumGap / 1e6 / gaps, gaps == 0 ? 0 : minGap / 1e6, maxGap / 1e6, minSize, maxSize, sumSize / (double) packets);
        }
        /** 첫 STATE가 올 때까지 기다린다. */
        boolean waitState(long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (last == null && System.currentTimeMillis() < end) Thread.sleep(2);
            return last != null;
        }
        boolean waitPlaying(long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (System.currentTimeMillis() < end) { byte[] d = last; if (d != null && stateOf(d) == 1) return true; Thread.sleep(5); }
            return false;
        }
        String result(long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (resultLine == null && System.currentTimeMillis() < end && !eof) Thread.sleep(20);
            return resultLine;
        }
        void close() { hello = false; closed = true; try { sock.close(); } catch (IOException e) { } if (udp != null) udp.close(); }
        void rst() { hello = false; closed = true; try { sock.setSoLinger(true, 0); sock.close(); } catch (IOException e) { } if (udp != null) udp.close(); }
    }

    static String[] f(String line) { return line.split("\\|", -1); }

    /** 방장이 방을 만들고 나머지가 들어온 뒤 방 번호를 돌려준다. */
    static int room(String name, Bot host, Bot... others) throws Exception {
        host.clear(); host.send("ROOM_CREATE|" + name);
        String rs = host.waitFor("ROOM_STATE|", 2000);
        int id = Integer.parseInt(f(rs)[1]);
        for (Bot b : others) { b.send("ROOM_JOIN|" + id); b.waitFor("ROOM_STATE|", 2000); }
        Thread.sleep(150);
        for (Bot b : others) b.clear();
        host.clear();
        return id;
    }

    /** 방장이 START를 보내고 전원이 START 줄을 받을 때까지 기다린다. 실패하면 null. */
    static boolean start(Out o, Bot host, Bot... all) throws Exception {
        host.send("START");
        boolean ok = true;
        for (Bot b : all) {
            String s = b.waitFor("START|", 3000);
            if (s == null) { o.p("  %s: 3초 안에 START 줄을 받지 못함 (받은 줄 %s)", b.nick, b.drain(100)); ok = false; }
        }
        return ok;
    }

    /** 경기가 끝날 때까지 임의 입력을 보낸다. */
    static Thread randomInput(Bot b, long seed) {
        Thread t = new Thread(() -> {
            Random r = new Random(seed); int dir = -1, bomb = 0, needle = 0;
            while (b.resultLine == null && !b.closed && !b.eof) {
                int nd = r.nextInt(5) - 1, nb = r.nextInt(100) < 12 ? 1 : 0, nn = 0;
                byte[] d = b.last;
                if (d != null && b.slot >= 0 && life(d, b.slot) == 1 && r.nextInt(4) == 0) nn = 1;
                if (nd != dir || nb != bomb || nn != needle) { b.input(nd, nb, nn); dir = nd; bomb = nb; needle = nn; }
                try { Thread.sleep(150 + r.nextInt(250)); } catch (InterruptedException e) { return; }
            }
        }, "rand-" + b.nick);
        t.setDaemon(true); t.start(); return t;
    }

    static String serverLogSince(int from, int max) {
        List<String> s;
        synchronized (serverLog) { s = new ArrayList<>(serverLog.subList(Math.min(from, serverLog.size()), serverLog.size())); }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.size() && i < max; i++) sb.append("     ").append(s.get(i)).append('\n');
        if (s.size() > max) sb.append("     ... 외 ").append(s.size() - max).append("줄\n");
        return sb.toString();
    }

    // ================================================================================================
    static Out A = new Out(), B = new Out(), C = new Out(), D = new Out(), E = new Out(), F = new Out();

    /** [A] 정상 흐름 + [F] 수치 */
    static void secA() throws Exception {
        Out o = A;
        Bot a = new Bot("alpha"), b = new Bot("beta");
        int id = room("A방", a, b);
        o.p("  방 %d: 방장 alpha, 입장 beta", id);
        long t0 = System.nanoTime();
        if (!start(o, a, a, b)) { o.p("  -> 실패: 서버가 START에 응답하지 않음"); a.close(); b.close(); return; }
        o.p("  START 왕복 %.1f ms", (System.nanoTime() - t0) / 1e6);
        o.p("  alpha 받은 줄: %s", a.startLine);
        o.p("  beta  받은 줄: %s", b.startLine);
        String[] fa = f(a.startLine), fb = f(b.startLine);
        boolean seven = fa.length == 8 && fb.length == 8;
        o.p("  필드 수 8개: %s", seven ? "예" : "아니오 (" + fa.length + ", " + fb.length + ")");
        if (!seven) { a.close(); b.close(); return; }
        String[] na = fa[6].split(",", -1), nb = fb[6].split(",", -1);
        o.p("  seed/theme/udpPort 같음: %s, slot 서로 다름: %s (%s, %s), token 서로 다름: %s, 닉 목록 같음: %s",
                fa[1].equals(fb[1]) && fa[2].equals(fb[2]) && fa[3].equals(fb[3]), !fa[4].equals(fb[4]), fa[4], fb[4],
                !fa[5].equals(fb[5]), fa[6].equals(fb[6]));
        int empty = 0; for (String n : na) if (n.isEmpty()) empty++;
        o.p("  닉 목록 4칸: %s, 내 자리에 내 닉: alpha=%s beta=%s, AI(빈 문자열) 자리 %d개",
                na.length == 4, a.slot < na.length && na[a.slot].equals("alpha"), b.slot < nb.length && nb[b.slot].equals("beta"), empty);
        try { Game.Theme.valueOf(fa[2]); o.p("  theme \"%s\" = Game.Theme 이름: 예", fa[2]); } catch (Exception e) { o.p("  theme \"%s\" = Game.Theme 이름: 아니오", fa[2]); }

        a.udpOn(); b.udpOn();
        boolean sa = a.waitState(2000), sb = b.waitState(2000);
        o.p("  HELLO 후 첫 STATE: alpha %s, beta %s", sa ? String.format("%.1f ms", (a.firstAt - a.helloAt) / 1e6) : "2초 안에 못 받음",
                sb ? String.format("%.1f ms", (b.firstAt - b.helloAt) / 1e6) : "2초 안에 못 받음");
        if (!sa || !sb) { a.close(); b.close(); return; }
        try {
            byte[] d = a.last;
            Game mirror = new Game(Long.parseLong(fa[1]), Game.Theme.valueOf(fa[2]), na);
            Game g = StateCodec.decode(d, d.length, mirror);
            o.p("  StateCodec.decode(화면용 Game): 성공, 플레이어 %d명, 상태 %s, 남은 시간 %.1f초, 같은 객체 재사용 %s", g.players.size(), g.state, g.remaining, g == mirror);
        } catch (Exception e) { o.p("  StateCodec.decode 실패: %s", e); }

        long m0 = System.nanoTime();
        randomInput(a, 1); randomInput(b, 2);
        String ra = a.result(MATCH_WAIT), rb = b.result(5000);
        double secs = (System.nanoTime() - m0) / 1e9;
        String fsa = a.stats(), fsb = b.stats();
        byte[] fin = a.last;
        o.p("  임의 입력: alpha INPUT %d줄, beta INPUT %d줄", a.inputs, b.inputs);
        o.p("  RESULT: alpha [%s] / beta [%s] (경기 %.1f초)", ra, rb, secs);
        o.p("  두 사람이 같은 RESULT: %s", ra != null && ra.equals(rb));
        if (fin != null) {
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < countOf(fin); i++) s.append(i).append(':').append(LIFE[Math.min(2, life(fin, i))]).append(' ');
            o.p("  RESULT 직후 마지막 STATE: %s, 플레이어 %s", STATE[Math.min(3, stateOf(fin))], s.toString().trim());
        }
        int before = a.packets; Thread.sleep(1500);
        o.p("  RESULT 이후 1.5초 동안 추가로 받은 STATE: %d개", a.packets - before);

        F.p("  (경기 1판 = [A]의 첫 경기, %.1f초, 루프백)", secs);
        F.p("  alpha: %s", fsa);
        F.p("  beta : %s", fsb);
        synchronized (a) { if (a.packets > 0) F.p("  초당 수신 %.1f개 (alpha), 1명이 받는 양 약 %.2f KB/s (UDP/IP 머리말 28바이트 포함)", a.packets / secs, (a.sumSize / (double) a.packets + 28) * a.packets / secs / 1024); }

        if (ra == null) { o.p("  -> 실패: 경기가 끝나지 않음"); a.close(); b.close(); return; }
        a.clear(); b.clear();
        String oldA = a.token;
        boolean again = start(o, a, a, b);
        o.p("  같은 방에서 두 번째 START: %s", again ? "성공 " + a.startLine : "실패");
        if (again) {
            o.p("  새 token이 이전과 다름: %s", !a.token.equals(oldA));
            a.udpOn(); b.udpOn();
            o.p("  두 번째 경기 STATE 수신: alpha %s, beta %s", a.waitState(2000), b.waitState(2000));
            byte[] d = a.last;
            if (d != null) o.p("  두 번째 경기 첫 STATE seq=%d, 상태 %s", seqOf(d), STATE[Math.min(3, stateOf(d))]);
        }
        a.close(); b.close();
    }

    /** [B] 입력 반영 시간 */
    static void secB() throws Exception {
        Out o = B;
        Bot g = new Bot("gamma");
        room("B방", g);
        if (!start(o, g, g)) { o.p("  -> 실패: 1인 방 START에 응답 없음"); g.close(); return; }
        o.p("  1인 방 START: %s", g.startLine);
        g.udpOn();
        if (!g.waitPlaying(6000)) { o.p("  -> 실패: 6초 안에 PLAYING 상태 STATE를 받지 못함"); g.close(); return; }
        int s = g.slot;
        List<Double> lat = new ArrayList<>(); int fail = 0; StringBuilder dirs = new StringBuilder();
        for (int trial = 0; trial < 20; trial++) {
            byte[] d = g.last;
            if (life(d, s) != 0) { o.p("  %d번째 시도 전에 내 플레이어가 %s -> 중단", trial + 1, LIFE[Math.min(2, life(d, s))]); break; }
            int x = px(d, s), y = py(d, s), dir = -1;
            Set<String> bombAt = new HashSet<>(); for (int[] bb : bombs(d)) bombAt.add(bb[0] + "," + bb[1]);
            for (int c : new int[]{2, 1, 0, 3}) {
                int nx = x + Game.DIR[c][0], ny = y + Game.DIR[c][1];
                if (floor(d, nx, ny) && !bombAt.contains(nx + "," + ny)) { dir = c; break; }
            }
            if (dir < 0) { o.p("  갈 수 있는 칸이 없음 (%d,%d) -> 중단", x, y); break; }
            dirs.append(dir);
            long t0 = System.nanoTime(); g.input(dir, 0, 0);
            double ms = -1;
            while (System.nanoTime() - t0 < 1_000_000_000L) {
                byte[] n = g.last;
                if (n != d && (px(n, s) != x || py(n, s) != y)) { ms = (System.nanoTime() - t0) / 1e6; break; }
                Thread.sleep(0, 200_000);
            }
            g.input(-1, 0, 0);
            if (ms < 0) fail++; else lat.add(ms);
            Thread.sleep(350);
        }
        if (!lat.isEmpty()) {
            double sum = 0, max = 0, min = 1e9; for (double v : lat) { sum += v; max = Math.max(max, v); min = Math.min(min, v); }
            o.p("  INPUT|dir|0|0 -> STATE에서 내 위치가 바뀌기까지: %d회, 평균 %.1f / 최소 %.1f / 최대 %.1f ms, 1초 안에 안 바뀜 %d회", lat.size(), sum / lat.size(), min, max, fail);
            o.p("  사용한 방향(2=오른쪽 1=왼쪽 0=아래 3=위): %s", dirs);
            StringBuilder all = new StringBuilder(); for (double v : lat) all.append(String.format("%.0f ", v));
            o.p("  각 회(ms): %s", all.toString().trim());
        } else o.p("  -> 실패: INPUT 후 위치가 한 번도 바뀌지 않음 (%d회 시도)", fail);

        byte[] d = g.last; int x = px(d, s), y = py(d, s);
        long t0 = System.nanoTime(); g.input(-1, 1, 0); double ms = -1; int[] hit = null;
        while (System.nanoTime() - t0 < 1_000_000_000L) {
            for (int[] bb : bombs(g.last)) if (bb[2] == s) { hit = bb; break; }
            if (hit != null) { ms = (System.nanoTime() - t0) / 1e6; break; }
            Thread.sleep(0, 200_000);
        }
        g.input(-1, 0, 0);
        o.p("  INPUT|-1|1|0 (풍선) -> STATE bombs에 내 풍선: %s", hit == null ? "1초 안에 나타나지 않음"
                : String.format("%.1f ms 뒤 (%d,%d) owner=%d, 내 위치 (%d,%d)", ms, hit[0], hit[1], hit[2], x, y));
        g.close();
    }

    /** [C] 거절되는 경우 */
    static void secC() throws Exception {
        Out o = C; int log0 = serverLog.size();
        Bot h = new Bot("host"), m = new Bot("member"), x = new Bot("outsider");
        int id = room("C방", h, m);
        x.clear();
        o.p("  방 %d: 방장 host, 입장 member / 방 밖: outsider", id);
        caseC(o, m, "START", "방장이 아닌 사람의 START");
        caseC(o, x, "START", "방에 없는 사람의 START");
        caseC(o, x, "INPUT|2|0|0", "경기에 없는 사람의 INPUT");
        caseC(o, m, "INPUT|2|0|0", "경기 시작 전 INPUT");
        h.clear(); m.clear();
        h.send("START");
        String sh = h.waitFor("START|", 3000), sm = m.waitFor("START|", 3000);
        o.p("  (정상) host START -> host [%s] member [%s]", sh, sm);
        if (sh == null) { o.p("  -> 경기가 시작되지 않아 나머지 경기 중 항목은 건너뜀"); h.close(); m.close(); x.close(); return; }
        h.udpOn(); m.udpOn(); h.waitState(2000);
        caseC(o, h, "START", "경기 중 방장의 START");
        int uc = uncaught.size(); h.clear(); m.clear(); x.clear();
        x.send("ROOM_JOIN|" + id);
        List<String> rx = x.drain(600), rh = h.drain(100);
        o.p("  [경기 중인 방에 ROOM_JOIN|%d] outsider 응답 %s / 연결: %s%n     방장이 받은 줄 %s / 서버 스레드 예외 %d개",
                id, rx, x.alive(), rh, uncaught.size() - uc);
        for (String bad : new String[]{"INPUT", "INPUT|x|0|0", "INPUT|9|0|0", "INPUT|-2|0|0", "INPUT|2|5|0", "INPUT|2|0", "INPUT|2|0|0|extra"})
            caseC(o, m, bad, "형식이 틀린 INPUT");

        // 틀린 token의 HELLO: 새 UDP 소켓으로 보내고 STATE가 오는지 본다
        for (String hello : new String[]{"HELLO|wrong-token", "HELLO", "HELLO|", "HELLO|" + h.token + "x"}) {
            uc = uncaught.size();
            try (DatagramSocket u = new DatagramSocket()) {
                byte[] b = hello.getBytes(StandardCharsets.UTF_8);
                u.send(new DatagramPacket(b, b.length, new InetSocketAddress("127.0.0.1", h.udpPort)));
                u.setSoTimeout(1500);
                int got = 0; byte[] buf = new byte[StateCodec.MAX_PACKET];
                try { while (true) { u.receive(new DatagramPacket(buf, buf.length)); got++; } } catch (SocketTimeoutException e) { }
                o.p("  [UDP %-24s] 1.5초 동안 받은 STATE %d개, 서버 스레드 예외 %d개", "\"" + hello + "\"", got, uncaught.size() - uc);
            }
        }
        int before = h.packets; Thread.sleep(1000);
        o.p("  (대조) 올바른 token의 host는 같은 1초 동안 STATE %d개 수신", h.packets - before);
        h.close(); m.close(); x.close();
        Thread.sleep(300);
        o.p("  이 구획 동안의 서버 로그:%n%s", serverLogSince(log0, 30));
    }

    static void caseC(Out o, Bot b, String line, String label) throws InterruptedException {
        int uc = uncaught.size(); b.clear(); b.send(line);
        List<String> r = b.drain(600);
        o.p("  [%s] %s 보냄 %-22s 응답 %s / 연결: %s / 서버 스레드 예외 %d개", label, b.nick, "\"" + line + "\"", r.isEmpty() ? "(없음)" : r, b.alive(), uncaught.size() - uc);
    }

    /** [D] 경기 중 연결 끊김 */
    static void secD() throws Exception {
        Out o = D;
        Out normal = new Out(), reset = new Out();
        Thread t1 = new Thread(() -> { try { dropCase(normal, "정상 close", false); } catch (Exception e) { normal.p("  예외 %s", e); } });
        Thread t2 = new Thread(() -> { try { dropCase(reset, "RST (setSoLinger(true,0))", true); } catch (Exception e) { reset.p("  예외 %s", e); } });
        t1.start(); t2.start(); t1.join(); t2.join();
        o.sb.append(normal.sb).append(reset.sb);
    }

    static void dropCase(Out o, String label, boolean rst) throws Exception {
        String tag = rst ? "r" : "n";
        Bot stay = new Bot("stay_" + tag), gone = new Bot("gone_" + tag);
        int id = room("D방" + tag, stay, gone);
        o.p("  <%s> 방 %d", label, id);
        if (!start(o, stay, stay, gone)) { o.p("  -> 실패: START 없음"); stay.close(); gone.close(); return; }
        stay.udpOn(); gone.udpOn();
        if (!stay.waitPlaying(6000)) { o.p("  -> PLAYING 상태를 받지 못함"); }
        Thread.sleep(1000);
        int gs = gone.slot; byte[] d0 = stay.last;
        o.p("  끊기 직전 gone 자리 %d: (%d,%d) %s", gs, px(d0, gs), py(d0, gs), LIFE[Math.min(2, life(d0, gs))]);
        int uc = uncaught.size(); stay.clear();
        if (rst) gone.rst(); else gone.close();
        long cut = System.nanoTime();
        int p0 = stay.packets;
        StringBuilder trace = new StringBuilder(); int moves = 0, lx = px(d0, gs), ly = py(d0, gs);
        for (int i = 1; i <= 20; i++) {
            Thread.sleep(500);
            byte[] d = stay.last; int nx = px(d, gs), ny = py(d, gs);
            if (nx != lx || ny != ly) moves++;
            lx = nx; ly = ny;
            if (i % 2 == 0) trace.append(String.format("%d초 (%d,%d) %s; ", i / 2, nx, ny, LIFE[Math.min(2, life(d, gs))]));
            if (i == 6) o.p("  끊긴 뒤 3초 동안 stay가 받은 STATE %d개 (초당 %.1f)", stay.packets - p0, (stay.packets - p0) / ((System.nanoTime() - cut) / 1e9));
        }
        o.p("  끊긴 플레이어(자리 %d) 10초 추적: %s", gs, trace);
        o.p("  10초 동안 위치가 바뀐 횟수(0.5초 간격 표본) %d -> %s", moves, moves > 0 ? "누군가 계속 움직임(AI로 대체됐거나 마지막 입력 유지)" : "제자리");
        o.p("  stay가 받은 TCP 줄: %s", stay.drain(50));
        o.p("  서버 스레드 예외 %d개", uncaught.size() - uc);
        String r = stay.result(MATCH_WAIT);
        byte[] fin = stay.last;
        o.p("  경기 끝까지: RESULT [%s] (끊긴 뒤 %.1f초), 마지막 STATE %s, 끊긴 자리 %s", r, (System.nanoTime() - cut) / 1e9,
                STATE[Math.min(3, stateOf(fin))], LIFE[Math.min(2, life(fin, gs))]);
        o.p("  stay STATE 통계(경기 전체): %s", stay.stats());
        stay.close();
    }

    /** [E] 동시성 */
    static void secE() throws Exception {
        Out o = E; int uc0 = uncaught.size();
        Bot[] four = new Bot[4];
        for (int i = 0; i < 4; i++) four[i] = new Bot("e" + i);
        int id = room("E방", four[0], four[1], four[2], four[3]);
        o.p("  <E1> 방 %d에 봇 4명 (AI 0명)", id);
        if (!start(o, four[0], four)) { o.p("  -> 실패"); for (Bot b : four) b.close(); return; }
        for (Bot b : four) b.udpOn();
        four[0].waitPlaying(6000);
        spam(o, four, 3000, 5000);
        o.p("  E1 동안 서버 스레드 예외 %d개", uncaught.size() - uc0);
        for (Bot b : four) b.close();

        int uc1 = uncaught.size();
        Bot[][] rooms = new Bot[3][2]; Bot[] all = new Bot[6];
        for (int r = 0; r < 3; r++) for (int i = 0; i < 2; i++) all[r * 2 + i] = rooms[r][i] = new Bot("e" + r + "_" + i);
        int[] ids = new int[3];
        for (int r = 0; r < 3; r++) ids[r] = room("E방" + r, rooms[r][0], rooms[r][1]);
        o.p("  <E2> 방 3개(%d, %d, %d)에 2명씩, 세 방장이 동시에 START", ids[0], ids[1], ids[2]);
        for (int r = 0; r < 3; r++) rooms[r][0].send("START");
        int started = 0;
        for (Bot b : all) if (b.waitFor("START|", 3000) != null) started++;
        o.p("  START 받은 봇 %d/6, token 6개 모두 다름: %s", started, new HashSet<>(Arrays.asList(Arrays.stream(all).map(b -> b.token).toArray())).size() == 6);
        for (Bot b : all) b.udpOn();
        for (Bot b : all) b.waitPlaying(6000);
        spam(o, all, 2000, 5000);
        o.p("  E2 동안 서버 스레드 예외 %d개", uncaught.size() - uc1);
        for (Bot b : all) b.close();
    }

    /** burst줄을 쉬지 않고 보낸 다음 ms 동안 1ms마다 1줄씩 보내고, 그동안의 STATE 수신을 잰다. */
    static void spam(Out o, Bot[] bots, int burst, int ms) throws Exception {
        for (Bot b : bots) b.resetStats();
        Thread[] ts = new Thread[bots.length]; long[] took = new long[bots.length]; int[] sent = new int[bots.length];
        for (int i = 0; i < bots.length; i++) {
            final int k = i; final Bot b = bots[i];
            ts[i] = new Thread(() -> {
                long t0 = System.nanoTime(); int n = 0;
                for (; n < burst; n++) b.input(n % 5 - 1, n % 97 == 0 ? 1 : 0, 0);
                took[k] = System.nanoTime() - t0;
                long end = System.currentTimeMillis() + ms;
                while (System.currentTimeMillis() < end) { b.input(n % 5 - 1, n % 97 == 0 ? 1 : 0, 0); n++; LockSupportPark(); }
                b.input(-1, 0, 0); sent[k] = n + 1;
            }, "spam-" + b.nick);
        }
        for (Thread t : ts) t.start();
        for (Thread t : ts) t.join();
        Thread.sleep(200);
        for (int i = 0; i < bots.length; i++) {
            Bot b = bots[i];
            b.clear(); long t0 = System.nanoTime(); String alive = b.alive(); double rtt = (System.nanoTime() - t0) / 1e6;
            o.p("    %-6s INPUT %d줄 (처음 %d줄 %.1f ms) | %s | 직후 ROOM_LIST 왕복 %.1f ms, %s%s", b.nick, sent[i], burst, took[i] / 1e6, b.stats(), rtt, alive,
                    b.resultLine != null ? " | 측정 중 경기 종료 " + b.resultLine : "");
        }
    }
    static void LockSupportPark() { java.util.concurrent.locks.LockSupport.parkNanos(1_000_000); }

    // ================================================================================================
    public static void main(String[] args) throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { uncaught.add(t.getName() + " <- " + e); real.println("!! 잡히지 않은 예외 " + t.getName() + " <- " + e); });
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8") {   // 서버 로그는 모아 두고 필요한 곳에서만 찍는다
            @Override public void println(String s) {
                if (s != null && (s.startsWith("[SERVER]") || s.startsWith("[UDP]") || s.startsWith("[MATCH]") || s.startsWith("["))
                        && !Thread.currentThread().getName().equals("main")) serverLog.add(s);
                else real.println(s);
            }
        });
        Thread s = new Thread(() -> GameServer.main(new String[]{String.valueOf(PORT)}), "server-main");
        s.setDaemon(true); s.start(); Thread.sleep(500);
        long t0 = System.currentTimeMillis();

        System.err.println("... [C] 거절되는 경우");
        secC();
        System.err.println("... [A][F] 정상 흐름, [B] 입력 반영, [D] 끊김 (동시에, 최대 약 3분)");
        Thread ta = new Thread(() -> { try { secA(); } catch (Exception e) { A.p("  예외 %s", e); } }, "secA");
        Thread tb = new Thread(() -> { try { secB(); } catch (Exception e) { B.p("  예외 %s", e); } }, "secB");
        Thread td = new Thread(() -> { try { secD(); } catch (Exception e) { D.p("  예외 %s", e); } }, "secD");
        ta.start(); tb.start(); td.start(); ta.join(); tb.join(); td.join();
        System.err.println("... [E] 동시성");
        secE();

        real.println("[A] 정상 흐름: 봇 2명 -> 방 -> START -> HELLO/STATE -> 임의 INPUT -> RESULT -> 두 번째 START");
        real.print(A.sb);
        real.println("[B] 입력 반영: INPUT을 보낸 뒤 STATE에 나타나기까지 (1인 방, AI 3명)");
        real.print(B.sb);
        real.println("[C] 거절되는 경우");
        real.print(C.sb);
        real.println("[D] 경기 중 한 명이 연결을 끊음 (두 방에서 동시에)");
        real.print(D.sb);
        real.println("[E] 동시성: INPUT을 쉬지 않고 보내는 동안의 STATE");
        real.print(E.sb);
        real.println("[F] 수치: STATE 수신 간격, 패킷 크기, 경기 1판 동안의 패킷 수와 손실");
        real.print(F.sb);
        real.printf("[끝] 전체 %.1f초, 잡히지 않은 예외 %d개 %s%n", (System.currentTimeMillis() - t0) / 1e3, uncaught.size(), uncaught);
        synchronized (serverLog) {
            long errs = serverLog.stream().filter(l -> l.contains("Exception") || l.contains("오류")).count();
            real.println("     서버 로그 " + serverLog.size() + "줄 중 'Exception'/'오류'가 들어간 줄 " + errs + "개");
            serverLog.stream().filter(l -> l.contains("Exception") || l.contains("오류")).limit(15).forEach(l -> real.println("     " + l));
        }
        System.exit(0);
    }
}
