package arcade;

import arcade.core.Game;
import arcade.core.StateCodec;
import arcade.net.BadMessageException;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/** 11주차 실험(서버): STATE 크기, UDP의 손실·순서·잘림·무응답. 실행: java -cp build/classes arcade.ExpUdp */
public class ExpUdp {
    /** 비교용: 같은 내용을 '|'로 구분한 문자열로 적었을 때 */
    static String text(Game g, int seq) {
        StringBuilder s = new StringBuilder("STATE|").append(seq).append('|').append(g.state).append('|').append(Math.round(g.remaining * 10)).append('|');
        for (int y = 0; y < Game.ROWS; y++) for (int x = 0; x < Game.COLS; x++) s.append(g.tiles[y][x] | (g.items[y][x] == null ? 0 : g.items[y][x].ordinal() + 1) << 2);
        s.append('|');
        for (Game.Player p : g.players) s.append(p.x).append(',').append(p.y).append(',').append(p.fromX).append(',').append(p.fromY).append(',').append(p.facing).append(',').append(p.life.ordinal()).append(',')
                .append(p.capacity).append(',').append(p.power).append(',').append(p.speed).append(',').append(p.needles).append(',').append(Math.round(p.motion * 1000)).append(',').append(Math.round(p.moveDuration * 1000)).append(',')
                .append(Math.round(p.trapped * 1000)).append(',').append(Math.round(p.invulnerable * 1000)).append(',').append((float) p.walk).append(';');
        s.append('|');
        for (Game.Bomb b : g.bombs) s.append(b.x).append(',').append(b.y).append(',').append(b.owner).append(',').append(b.power).append(',').append(Math.round(b.fuse * 1000)).append(';');
        s.append('|');
        for (Game.Blast b : g.blasts) s.append(b.x).append(',').append(b.y).append(',').append(Math.round(b.ttl * 1000)).append(';');
        return s.append('|').append(g.result).toString();
    }

    public static void main(String[] a) throws Exception {
        System.out.println("[1] STATE 한 장의 크기 (seed=7, 3분 경기, 매 틱 측정)");
        Game g = new Game(7, Game.Mode.SOLO, Game.Theme.VILLAGE, 0); Random in = new Random(7);
        long sumB = 0, sumT = 0; int minB = 9999, maxB = 0, minT = 9999, maxT = 0, n = 0, maxBlast = 0; byte[] biggest = null;
        while (g.state != Game.State.FINISHED) {
            Game.Player me = g.players.get(0); if (in.nextInt(90) == 0) g.place(me); g.move(me, in.nextInt(4));
            g.update(1.0 / 60); n++;
            byte[] b = StateCodec.encode(g, n); int t = text(g, n).getBytes(StandardCharsets.UTF_8).length + 1;
            sumB += b.length; sumT += t; minB = Math.min(minB, b.length); minT = Math.min(minT, t); maxT = Math.max(maxT, t);
            if (b.length > maxB) { maxB = b.length; biggest = b; } maxBlast = Math.max(maxBlast, g.blasts.size());
        }
        System.out.printf("  틱 수 %d, 결과 %s, 동시에 존재한 물줄기 최대 %d칸%n", n, g.result, maxBlast);
        System.out.printf("  이진(DataOutputStream)  최소 %d  평균 %.1f  최대 %d 바이트%n", minB, sumB / (double) n, maxB);
        System.out.printf("  문자열('|' 구분, UTF-8) 최소 %d  평균 %.1f  최대 %d 바이트%n", minT, sumT / (double) n, maxT);
        double avg = sumB / (double) n;
        System.out.printf("  1명에게 보내는 양(이진+UDP/IP 머리말 28바이트): 60Hz %.1f KB/s, 20Hz %.1f KB/s%n", (avg + 28) * 60 / 1024, (avg + 28) * 20 / 1024);
        Game back = StateCodec.decode(biggest, biggest.length, null);
        System.out.println("  가장 큰 패킷을 다시 해석: 플레이어 " + back.players.size() + "명, 풍선 " + back.bombs.size() + "개, 물줄기 " + back.blasts.size() + "칸");

        DatagramSocket rx = new DatagramSocket(5611), tx = new DatagramSocket();
        InetSocketAddress to = new InetSocketAddress("127.0.0.1", 5611);
        byte[] buf = new byte[StateCodec.MAX_PACKET]; DatagramPacket p = new DatagramPacket(buf, buf.length);
        byte[] one = StateCodec.encode(g, 1);

        System.out.println("[2] 같은 PC(루프백)에서 60Hz로 10초 전송");
        Thread sender = new Thread(() -> { try { long next = System.nanoTime();
            for (int i = 1; i <= 600; i++) { byte[] d = StateCodec.encode(g, i); tx.send(new DatagramPacket(d, d.length, to)); next += 16_666_667L; long w = next - System.nanoTime(); if (w > 0) Thread.sleep(w / 1_000_000, (int) (w % 1_000_000)); }
        } catch (Exception e) { System.out.println(e); } });
        sender.start(); rx.setSoTimeout(500); int got = 0, order = 0, last = 0;
        try { while (true) { p.setLength(buf.length); rx.receive(p); int seq = StateCodec.seq(buf, p.getLength()); got++; if (seq < last) order++; last = Math.max(last, seq); } } catch (SocketTimeoutException e) { }
        System.out.printf("  보냄 600, 받음 %d, 순서가 뒤바뀐 것 %d%n", got, order);

        System.out.println("[3] 받는 쪽이 느릴 때: 쉬지 않고 20000개 전송, 받는 쪽은 전송이 끝난 뒤에 읽기 시작");
        System.out.println("  수신 버퍼(SO_RCVBUF) " + rx.getReceiveBufferSize() + "바이트, 패킷 1개 " + one.length + "바이트");
        int sendErr = 0;
        for (int i = 1; i <= 20000; i++) { byte[] d = StateCodec.encode(g, i); try { tx.send(new DatagramPacket(d, d.length, to)); } catch (IOException e) { sendErr++; } }
        got = 0; last = 0; int first = 0;
        try { while (true) { p.setLength(buf.length); rx.receive(p); int seq = StateCodec.seq(buf, p.getLength()); if (got++ == 0) first = seq; last = seq; } } catch (SocketTimeoutException e) { }
        System.out.printf("  보냄 20000 (send 예외 %d), 받음 %d (seq %d ~ %d), 사라짐 %d (%.1f%%)%n", sendErr, got, first, last, 20000 - sendErr - got, (20000 - sendErr - got) * 100.0 / 20000);

        System.out.println("[4] 받는 쪽 버퍼가 패킷보다 작을 때 (64바이트 버퍼)");
        byte[] small = new byte[64]; DatagramPacket sp = new DatagramPacket(small, small.length);
        tx.send(new DatagramPacket(one, one.length, to)); rx.receive(sp);
        System.out.println("  보낸 길이 " + one.length + ", receive 후 getLength() = " + sp.getLength() + " (예외 없음, 나머지는 버려짐)");
        try { StateCodec.decode(small, sp.getLength(), null); System.out.println("  해석 성공?"); }
        catch (BadMessageException e) { System.out.println("  StateCodec: BadMessageException: " + e.getMessage()); }

        System.out.println("[5] 받을 프로그램이 없는 포트로 보내면");
        try { tx.send(new DatagramPacket(one, one.length, new InetSocketAddress("127.0.0.1", 5619))); System.out.println("  UDP send: 예외 없음 (보낸 쪽은 도착 여부를 모름)"); }
        catch (IOException e) { System.out.println("  UDP send: " + e); }
        try { new Socket("127.0.0.1", 5619).close(); System.out.println("  TCP 연결: 성공?"); }
        catch (IOException e) { System.out.println("  TCP 연결: " + e); }

        System.out.println("[6] 아무도 보내지 않을 때 receive");
        rx.setSoTimeout(500); long t0 = System.nanoTime();
        try { rx.receive(p); } catch (SocketTimeoutException e) { System.out.printf("  setSoTimeout(500): %d ms 뒤 %s%n", (System.nanoTime() - t0) / 1_000_000, e); }
        System.out.println("[7] receive로 막혀 있는 스레드를 끝내는 방법");
        rx.setSoTimeout(0);
        Thread blocked = new Thread(() -> { try { rx.receive(new DatagramPacket(new byte[8], 8)); } catch (IOException e) { System.out.println("  다른 스레드에서 close() -> receive가 던진 예외: " + e); } });
        blocked.start(); Thread.sleep(200); rx.close(); blocked.join(1000); tx.close();
    }
}
