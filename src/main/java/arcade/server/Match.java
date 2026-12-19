package arcade.server;

import arcade.core.Game;
import arcade.core.StateCodec;
import arcade.net.Protocol;
import java.net.SocketAddress;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * 방 하나의 경기 1판. 틱 스레드 1개가 60Hz로 Game을 진행하고 3틱마다 STATE를 UDP로 보낸다.
 * 틱이 밀려 따라잡는 동안에는 STATE를 보내지 않고, 따라잡은 뒤 최신 상태 한 장만 보낸다.
 * Game 객체는 틱 스레드만 접근한다(만드는 것은 START를 처리한 스레드지만 Thread.start() 전에 끝난다).
 * 다른 스레드는 아래 원자적 배열과 큐에만 쓴다: ClientHandler는 키 상태와 퇴장, UDP 수신 스레드는 주소.
 */
public class Match implements Runnable {
    static final long STALE_NANOS = 3_000_000_000L;      // 3초 동안 HELLO가 없으면 그 주소로는 그만 보낸다
    static final int SEND_EVERY = 3;                      // 60Hz / 3 = 초당 20회
    static final long TICK_NANOS = 16_666_667L;           // 60Hz
    static final long MAX_LAG_NANOS = 250_000_000L;       // 이보다 더 밀리면 따라잡지 않고 기준 시각을 옮긴다

    final Room room;
    private final MatchUdp udp;
    private final Game game;
    private final int seed;
    private final String[] names = new String[4];        // AI 자리는 null
    private final String[] tokens = new String[4];
    private final AtomicReferenceArray<ClientHandler> seats = new AtomicReferenceArray<>(4);   // 나가면 null
    private final AtomicIntegerArray keys = new AtomicIntegerArray(4);       // (dir+1) | bomb<<3 | needle<<4
    private final AtomicReferenceArray<SocketAddress> addresses = new AtomicReferenceArray<>(4);
    private final AtomicLongArray heard = new AtomicLongArray(4);            // 마지막 HELLO 시각(nanoTime)
    private final Queue<Integer> dropped = new ConcurrentLinkedQueue<>();    // 나간 자리. 틱 스레드가 꺼내 탈락 처리
    private int humans;                                                      // 틱 스레드만 사용

    /** Room의 잠금 안에서 호출된다. seated[i]는 자리 i에 앉은 사람, 빈 자리는 null(AI). */
    Match(Room room, ClientHandler[] seated, MatchUdp udp, Game.Theme theme, Game.Mode mode) {
        this.room = room; this.udp = udp;
        seed = ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
        for (int i = 0; i < 4; i++) {
            if (seated[i] == null) continue;
            seats.set(i, seated[i]);
            names[i] = seated[i].nickname;
            tokens[i] = udp.register(this, i);
            humans++;
        }
        game = new Game(seed, mode, theme, names);     // 이름이 null인 자리는 Game이 AI로 채운다
    }

    /** 자리마다 다른 START 줄(slot, token)을 보내고 틱 스레드를 시작한다. */
    void begin() {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < 4; i++) { if (i > 0) list.append(','); if (names[i] != null) list.append(names[i]); }
        for (int i = 0; i < 4; i++) {
            ClientHandler c = seats.get(i);
            if (c != null) c.send(Protocol.join(Protocol.START, String.valueOf(seed), game.theme.name(),
                    String.valueOf(udp.port()), String.valueOf(i), tokens[i], list.toString(), modeName()));
        }
        System.out.println("[MATCH] 방 " + room.id + " 경기 시작 seed=" + seed + " 맵=" + game.theme + " 모드=" + modeName() + " 자리=" + list);
        Thread t = new Thread(this, "match-" + room.id);
        t.setDaemon(true); t.start();
    }

    // ---- 다른 스레드가 호출하는 메소드: 원자적 배열과 큐만 건드린다 ----

    /** ClientHandler 스레드. 눌린 키 상태를 덮어쓰기만 하고, 실제 적용은 다음 틱에서 한다. */
    void input(ClientHandler c, int dir, boolean bomb, boolean needle) {
        int slot = slotOf(c);
        if (slot >= 0) keys.set(slot, (dir + 1) | (bomb ? 1 << 3 : 0) | (needle ? 1 << 4 : 0));
    }

    /** ClientHandler 스레드(Room의 잠금 안). 경기 중에 방을 나가거나 연결이 끊긴 경우. */
    void leave(ClientHandler c) {
        int slot = slotOf(c);
        if (slot >= 0 && seats.compareAndSet(slot, c, null)) dropped.add(slot);
    }

    /** UDP 수신 스레드. 보낸 쪽 주소는 NAT를 거치면 바뀔 수 있으므로 HELLO마다 새로 기억한다. */
    void hello(int slot, SocketAddress from) {
        if (seats.get(slot) == null) return;
        heard.set(slot, System.nanoTime());
        SocketAddress old = addresses.getAndSet(slot, from);
        if (!from.equals(old)) System.out.println("[MATCH] 방 " + room.id + " 자리 " + slot + " UDP 주소 " + from);
    }

    void bye(int slot) { addresses.set(slot, null); }

    private int slotOf(ClientHandler c) {
        for (int i = 0; i < 4; i++) if (seats.get(i) == c) return i;
        return -1;
    }

    // ---- 틱 스레드 ----

    @Override public void run() {
        Pacer pacer = new Pacer(TICK_NANOS, MAX_LAG_NANOS);
        int seq = 0;
        boolean behind = false, due = false;                 // behind: 이번 틱이 늦게 시작됨, due: 보낼 차례가 지났는데 아직 안 보냄
        String result = null;
        for (int tick = 1; ; tick++) {
            for (Integer slot; (slot = dropped.poll()) != null; ) {         // 나간 사람 탈락 처리
                game.forfeit(game.players.get(slot));
                addresses.set(slot, null); udp.unregister(tokens[slot]); humans--;
                System.out.println("[MATCH] 방 " + room.id + " 자리 " + slot + " 퇴장 -> 탈락, 남은 사람 " + humans + "명");
            }
            if (humans == 0) break;                                         // 결과를 받을 사람이 없다
            if (game.state == Game.State.PLAYING)
                for (int i = 0; i < 4; i++) if (seats.get(i) != null) apply(game.players.get(i), keys.get(i));
            game.update(1.0 / 60);
            if (game.state == Game.State.FINISHED) {
                broadcast(StateCodec.encode(game, ++seq));                  // 마지막 장면을 한 번 더 보낸다
                result = Protocol.join(Protocol.RESULT, String.valueOf(game.winner), message());
                break;
            }
            if (tick % SEND_EVERY == 0) due = true;
            if (due && !behind) { broadcast(StateCodec.encode(game, ++seq)); due = false; }   // 밀린 틱에서는 보내지 않는다
            behind = pacer.await();
        }
        for (String token : tokens) udp.unregister(token);
        System.out.println("[MATCH] 방 " + room.id + " 경기 종료 " + (result != null ? result : "(남은 사람 없음)") + " STATE " + seq + "개"
                + ", 따라잡은 틱 " + pacer.catchUps + ", 기준 시각 재설정 " + pacer.resets + "회");
        room.finish(this, result);
    }

    /** 오프라인 Main.Panel.input과 같은 순서: 바늘 -> 풍선 -> 이동. */
    private void apply(Game.Player p, int k) {
        if ((k & 1 << 4) != 0) game.needle(p);
        if ((k & 1 << 3) != 0) game.place(p);
        int dir = (k & 7) - 1;
        if (dir >= 0) game.move(p, dir);
    }

    private String modeName() { return game.mode == Game.Mode.TEAM ? Protocol.TEAM : Protocol.FREE; }

    private String message() {
        if (game.winner < 0) return game.humanLeft() ? "무승부" : "참가자 전원 탈락";
        if (game.mode == Game.Mode.TEAM) {
            StringBuilder sb = new StringBuilder();
            for (Game.Player p : game.players) if (p.team == game.winner) sb.append(sb.length() > 0 ? ", " : "").append(p.bot ? "AI" : p.name);
            return (game.winner + 1) + "팀 승리! (" + sb + ")";
        }
        Game.Player w = game.players.get(game.winner);
        return (w.bot ? "AI(" + w.name + ")" : w.name) + " 승리!";
    }

    private void broadcast(byte[] data) {
        long now = System.nanoTime();
        for (int i = 0; i < 4; i++) {
            SocketAddress to = addresses.get(i);
            if (to == null) continue;
            if (now - heard.get(i) > STALE_NANOS) {
                if (addresses.compareAndSet(i, to, null))
                    System.out.println("[MATCH] 방 " + room.id + " 자리 " + i + " 3초간 HELLO 없음 -> 전송 중단");
                continue;
            }
            udp.send(data, to);
        }
    }
}
