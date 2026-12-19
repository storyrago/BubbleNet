package arcade.server;

import arcade.core.Game;
import arcade.net.Protocol;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 서버 전체 방 목록. 방이 생기거나 인원이 바뀌면 접속한 모든 클라이언트에게 새 목록을 보낸다. */
public class Rooms {
    private final Map<Integer, Room> map = new TreeMap<>();
    private int nextId = 1;
    private final List<ClientHandler> clients;
    MatchUdp udp;                                   // GameServer.serve가 클라이언트를 받기 전에 넣어 둔다

    Rooms(List<ClientHandler> clients) { this.clients = clients; }

    synchronized Room create(String name, ClientHandler c) {
        leaveCurrent(c);
        Room room = new Room(nextId++, name, this);
        map.put(room.id, room);
        System.out.println("[SERVER] " + c.nickname + " 방 생성: " + room.id + "(" + name + ")");
        room.join(c);
        broadcastList();
        return room;
    }

    synchronized boolean join(int id, ClientHandler c) {
        Room room = map.get(id);
        if (room == null) { c.send(Protocol.join(Protocol.SYS, "존재하지 않는 방입니다: " + id)); return false; }
        if (c.room == room) return true;
        if (room.playing()) { c.send(Protocol.join(Protocol.ERR, "ROOM_JOIN: 경기 중인 방에는 들어갈 수 없음: " + id)); return false; }
        if (room.size() >= Room.MAX_MEMBERS) { c.send(Protocol.join(Protocol.ERR, "ROOM_JOIN: 방이 가득 참 (" + Room.MAX_MEMBERS + "명): " + id)); return false; }
        leaveCurrent(c);
        System.out.println("[SERVER] " + c.nickname + " 방 입장: " + id);
        room.join(c);
        broadcastList();
        return true;
    }

    /** 경기 시작도 Rooms의 잠금 안에서 한다. 그래서 join의 playing() 검사와 실제 입장 사이에 경기가 시작되지 않는다. theme이 null이면 방 설정대로. */
    synchronized void start(ClientHandler c, Game.Theme theme, Game.Mode mode) {
        reply(c, c.room == null ? "START: 먼저 방에 입장하세요" : c.room.start(c, udp, theme, mode));
    }

    /** 방 설정(맵, 모드)을 바꾼다. 방장만 할 수 있다. */
    synchronized void set(ClientHandler c, Game.Theme theme, Game.Mode mode) {
        reply(c, c.room == null ? "ROOM_SET: 먼저 방에 입장하세요" : c.room.set(c, theme, mode));
    }

    /** 빈 자리로 옮긴다. 입장과 같은 잠금 안에서 처리하므로 두 사람이 같은 자리를 동시에 요청해도 한 명만 앉는다. */
    synchronized void seat(ClientHandler c, int seat) {
        reply(c, c.room == null ? "SEAT: 먼저 방에 입장하세요" : c.room.seat(c, seat));
    }

    private static void reply(ClientHandler c, String error) {
        if (error != null) c.send(Protocol.join(Protocol.ERR, error));
    }

    /** 방에서 나간다. 방 관련 변경은 모두 Rooms의 잠금을 먼저 잡고 Room으로 들어간다(잠금 순서 고정). */
    synchronized void leave(ClientHandler c) {
        if (c.room == null) return;
        leaveCurrent(c);
        broadcastList();
    }

    private void leaveCurrent(ClientHandler c) {
        Room room = c.room;
        if (room == null) return;
        room.leave(c);
        if (room.size() == 0) map.remove(room.id);
    }

    /** 방 목록이 바뀔 때마다 호출한다. 방에 들어가 있지 않은 사람도 목록을 봐야 하므로 전원에게 보낸다. */
    private void broadcastList() {
        String msg = Protocol.join(Protocol.ROOM_LIST, list());
        synchronized (clients) {                    // Vector를 순회하는 동안 add/remove를 막는다
            for (ClientHandler c : clients) c.send(msg);
        }
    }

    synchronized String list() {
        StringBuilder sb = new StringBuilder();
        for (Room r : map.values()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(r.id).append(',').append(r.name).append(',').append(r.size());
        }
        return sb.toString();
    }
}
