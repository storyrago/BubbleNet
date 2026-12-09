package arcade.server;

import arcade.core.Game;
import arcade.net.Protocol;
import java.util.ArrayList;
import java.util.List;

/** 방 하나. 참가자 목록을 바꾸는 메소드와 순회하는 메소드를 모두 synchronized로 묶는다. */
public class Room {
    static final int MAX_MEMBERS = 4;              // 경기 자리 수와 같다. 입장 단계에서 막는다
    final int id;
    final String name;
    ClientHandler host;
    volatile Match match;                              // 경기 중이면 null이 아님. INPUT을 넘길 때 잠금 없이 읽는다
    private final Rooms rooms;
    private final List<ClientHandler> members = new ArrayList<>();

    Room(int id, String name, Rooms rooms) { this.id = id; this.name = name; this.rooms = rooms; }

    synchronized void join(ClientHandler c) {
        members.add(c); c.room = this;
        if (host == null) host = c;
        broadcast(Protocol.join(Protocol.SYS, c.nickname + "님이 입장했습니다"));
        sendState();
    }

    synchronized void leave(ClientHandler c) {
        if (match != null) match.leave(c);             // 경기 중이면 탈락 처리(큐에 넣기만 하고 바로 돌아온다)
        members.remove(c); c.room = null;
        if (members.isEmpty()) return;                 // 빈 방은 Rooms.leaveCurrent가 목록에서 지운다
        if (host == c) host = members.get(0);          // 방장 위임: 가장 먼저 들어온 사람
        broadcast(Protocol.join(Protocol.SYS, c.nickname + "님이 퇴장했습니다"));
        sendState();
    }

    /** 경기를 시작한다. Rooms.start가 Rooms의 잠금을 잡고 호출하므로 시작과 입장이 동시에 일어나지 않는다. 거절 이유를 돌려준다. */
    synchronized String start(ClientHandler c, MatchUdp udp, Game.Theme theme, Game.Mode mode) {
        if (host != c) return "START: 방장만 경기를 시작할 수 있음";
        if (match != null) return "START: 이미 경기 중";
        if (members.size() > 4) return "START: 4명까지만 경기할 수 있음 (현재 " + members.size() + "명)";
        match = new Match(this, members, udp, theme, mode);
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

    /** 방 상태는 받는 사람마다 마지막 필드(방장 여부)가 달라서 한 명씩 따로 보낸다. 방장은 항상 목록의 첫 번째다. */
    private void sendState() {
        String head = Protocol.join(Protocol.ROOM_STATE, String.valueOf(id), names());
        for (ClientHandler m : members) m.send(Protocol.join(head, m == host ? "1" : "0"));
    }

    synchronized boolean playing() { return match != null; }

    synchronized void broadcast(String msg) {
        for (ClientHandler c : members) c.send(msg);
    }

    synchronized int size() { return members.size(); }

    synchronized String names() {
        StringBuilder sb = new StringBuilder();
        for (ClientHandler c : members) { if (sb.length() > 0) sb.append(','); sb.append(c.nickname); }
        return sb.toString();
    }
}
