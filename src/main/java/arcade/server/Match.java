package arcade.server;

import arcade.Game;
import arcade.StateCodec;
import arcade.net.Protocol;
import java.net.SocketAddress;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.LockSupport;

/**
 * 방 하나의 경기 1판. 틱 스레드 1개가 60Hz로 Game을 진행하고 3틱마다 STATE를 UDP로 보낸다.
 * Game 객체는 틱 스레드만 접근한다(만드는 것은 START를 처리한 스레드지만 Thread.start() 전에 끝난다).
 * 다른 스레드는 아래 원자적 배열과 큐에만 쓴다: ClientHandler는 키 상태와 퇴장, UDP 수신 스레드는 주소.
 */
public class Match implements Runnable {
    static final long STALE_NANOS = 3_000_000_000L;      // 3초 동안 HELLO가 없으면 그 주소로는 그만 보낸다
    static final int SEND_EVERY = 3;                      // 60Hz / 3 = 초당 20회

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

    /** Room의 잠금 안에서 호출된다. members 순서가 곧 자리 번호. */
    Match(Room room, List<ClientHandler> members, MatchUdp udp) {
        this.room = room; this.udp = udp;
        seed = ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
        for (int i = 0; i < members.size(); i++) {
            seats.set(i, members.get(i));
            names[i] = members.get(i).nickname;
            tokens[i] = udp.register(this, i);
        }
        humans = members.size();
        game = new Game(seed, Game.Theme.VILLAGE, names);
    }

    /** 자리마다 다른 START 줄(slot, token)을 보내고 틱 스레드를 시작한다. */
    void begin() {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < 4; i++) { if (i > 0) list.append(','); if (names[i] != null) list.append(names[i]); }
        for (int i = 0; i < 4; i++) {
            ClientHandler c = seats.get(i);
            if (c != null) c.send(Protocol.join(Protocol.START, String.valueOf(seed), game.theme.name(),
                    String.valueOf(udp.port()), String.valueOf(i), tokens[i], list.toString()));
        }
        System.out.println("[MATCH] 방 " + room.id + " 경기 시작 seed=" + seed + " 자리=" + list);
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
        long next = System.nanoTime();
        int seq = 0;
        String result = null;
        for (int tick = 1; ; tick++) {
            for (Integer slot; (slot = dropped.poll()) != null; ) {         // 나간 사람 탈락 처리
                game.forfeit(game.players.get(slot));
                addresses.set(slot, null); udp.unregister(tokens[slot]); humans--;
                System.out.println("[MATCH] 방 " + room.id + " 자리 " + slot + " 연결 끊김 -> 탈락, 남은 사람 " + humans + "명");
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
            if (tick % SEND_EVERY == 0) broadcast(StateCodec.encode(game, ++seq));
            next += 16_666_667L;
            long wait = next - System.nanoTime();
            if (wait > 0) LockSupport.parkNanos(wait);
        }
        for (String token : tokens) udp.unregister(token);
        System.out.println("[MATCH] 방 " + room.id + " 경기 종료 " + (result != null ? result : "(남은 사람 없음)") + " STATE " + seq + "개");
        room.finish(this, result);
    }

    /** 오프라인 Main.Panel.input과 같은 순서: 바늘 -> 풍선 -> 이동. */
    private void apply(Game.Player p, int k) {
        if ((k & 1 << 4) != 0) game.needle(p);
        if ((k & 1 << 3) != 0) game.place(p);
        int dir = (k & 7) - 1;
        if (dir >= 0) game.move(p, dir);
    }

    private String message() {
        if (game.winner < 0) return "무승부";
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
