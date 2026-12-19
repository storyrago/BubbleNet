package arcade.server;

import arcade.core.Game;
import arcade.net.Protocol;
import java.util.ArrayList;
import java.util.List;

/**
 * 방 하나. 참가자 목록, 자리, 방 설정을 바꾸는 메소드와 순회하는 메소드를 모두 synchronized로 묶는다.
 * 참가자 목록(members)은 들어온 순서이고 첫 번째가 방장이다. 자리(seats)는 경기에서의 자리 번호 0~3이며
 * 들어올 때 가장 앞의 빈 자리를 받고, SEAT으로 다른 빈 자리로 옮길 수 있다.
 */
public class Room {
    static final int MAX_MEMBERS = 4;              // 경기 자리 수와 같다. 입장 단계에서 막는다
    final int id;
    final String name;
    ClientHandler host;
    volatile Match match;                              // 경기 중이면 null이 아님. INPUT을 넘길 때 잠금 없이 읽는다
    private final Rooms rooms;
    private final List<ClientHandler> members = new ArrayList<>();
    private final ClientHandler[] seats = new ClientHandler[MAX_MEMBERS];
    private Game.Theme theme = Game.Theme.VILLAGE;     // 방 설정. 방장이 ROOM_SET으로 바꾼다
    private Game.Mode mode = Game.Mode.SOLO;

    Room(int id, String name, Rooms rooms) { this.id = id; this.name = name; this.rooms = rooms; }

    synchronized void join(ClientHandler c) {
        members.add(c); c.room = this;
        for (int i = 0; i < seats.length; i++) if (seats[i] == null) { seats[i] = c; break; } // 가장 앞의 빈 자리
        if (host == null) host = c;
        broadcast(Protocol.join(Protocol.SYS, c.nickname + "님이 입장했습니다"));
        sendState();
        c.send(setting());                             // 방장이 이미 골라 둔 맵과 모드를 들어온 사람에게 알린다
    }

    synchronized void leave(ClientHandler c) {
        if (match != null) match.leave(c);             // 경기 중이면 탈락 처리(큐에 넣기만 하고 바로 돌아온다)
        members.remove(c); c.room = null;
        int seat = seatOf(c);
        if (seat >= 0) seats[seat] = null;
        if (members.isEmpty()) return;                 // 빈 방은 Rooms.leaveCurrent가 목록에서 지운다
        if (host == c) host = members.get(0);          // 방장 위임: 가장 먼저 들어온 사람
        broadcast(Protocol.join(Protocol.SYS, c.nickname + "님이 퇴장했습니다"));
        sendState();
    }

    /** 방 설정을 바꾸고 방 전원에게 알린다. 거절 이유를 돌려준다(null이면 성공). */
    synchronized String set(ClientHandler c, Game.Theme theme, Game.Mode mode) {
        if (host != c) return "ROOM_SET: 방장만 방 설정을 바꿀 수 있음";
        if (match != null) return "ROOM_SET: 경기 중에는 바꿀 수 없음";
        if (theme == this.theme && mode == this.mode) return null;      // 같은 값이면 다시 알리지 않는다
        this.theme = theme; this.mode = mode;
        broadcast(setting());
        return null;
    }

    /** c를 빈 자리 seat으로 옮긴다. 거절 이유를 돌려준다(null이면 성공). */
    synchronized String seat(ClientHandler c, int seat) {
        if (match != null) return "SEAT: 경기 중에는 자리를 바꿀 수 없음";
        if (seats[seat] == c) return null;
        if (seats[seat] != null) return "SEAT: 자리 " + seat + "에는 이미 " + seats[seat].nickname + "님이 있음";
        seats[seatOf(c)] = null; seats[seat] = c;
        sendState();
        return null;
    }

    /** 경기를 시작한다. Rooms.start가 Rooms의 잠금을 잡고 호출하므로 시작과 입장이 동시에 일어나지 않는다. 거절 이유를 돌려준다. */
    synchronized String start(ClientHandler c, MatchUdp udp, Game.Theme theme, Game.Mode mode) {
        if (host != c) return "START: 방장만 경기를 시작할 수 있음";
        if (match != null) return "START: 이미 경기 중";
        if (theme != null) set(c, theme, mode);        // START|theme|mode: 방 설정을 바꾸고 시작한다
        match = new Match(this, seats.clone(), udp, this.theme, this.mode);
        match.begin();
        return null;
    }

    /** 틱 스레드가 경기를 마치고 호출한다. 결과를 알리고 대기 상태로 돌아간다(다시 START 가능). */
    synchronized void finish(Match m, String result) {
        if (match != m) return;
        match = null;
        if (result != null) broadcast(result);
        sendState();
    }

    /** 방 상태는 받는 사람마다 host 필드(방장 여부)가 달라서 한 명씩 따로 보낸다. 방장은 항상 목록의 첫 번째다. */
    private void sendState() {
        StringBuilder names = new StringBuilder(), places = new StringBuilder();
        for (ClientHandler m : order()) {
            if (names.length() > 0) { names.append(','); places.append(','); }
            names.append(m.nickname); places.append(seatOf(m));
        }
        String head = Protocol.join(Protocol.ROOM_STATE, String.valueOf(id), names.toString());
        for (ClientHandler m : members) m.send(Protocol.join(head, m == host ? "1" : "0", places.toString()));
    }

    /** 방장을 맨 앞에, 나머지는 들어온 순서로. */
    private List<ClientHandler> order() {
        List<ClientHandler> list = new ArrayList<>(members);
        if (list.remove(host)) list.add(0, host);
        return list;
    }

    private String setting() {
        return Protocol.join(Protocol.ROOM_SET, theme.name(), mode == Game.Mode.TEAM ? Protocol.TEAM : Protocol.FREE);
    }

    private int seatOf(ClientHandler c) {
        for (int i = 0; i < seats.length; i++) if (seats[i] == c) return i;
        return -1;
    }

    synchronized boolean playing() { return match != null; }

    synchronized void broadcast(String msg) {
        for (ClientHandler c : members) c.send(msg);
    }

    synchronized int size() { return members.size(); }

    synchronized String names() {
        StringBuilder sb = new StringBuilder();
        for (ClientHandler c : order()) { if (sb.length() > 0) sb.append(','); sb.append(c.nickname); }
        return sb.toString();
    }
}
