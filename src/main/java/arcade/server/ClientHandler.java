package arcade.server;

import arcade.core.Game;
import arcade.net.BadMessageException;
import arcade.net.Protocol;
import java.io.*;
import java.net.Socket;
import java.util.List;

/** 클라이언트 한 명을 전담하는 서비스 스레드. readLine()이 null이면 상대가 연결을 끊은 것. */
public class ClientHandler extends Thread {
    private final Socket socket;
    private final Rooms rooms;
    private final List<ClientHandler> clients;
    private BufferedReader in;
    private PrintWriter out;
    private boolean sendFailed;
    String nickname = "?";
    Room room;

    ClientHandler(Socket socket, Rooms rooms, List<ClientHandler> clients) {
        this.socket = socket; this.rooms = rooms; this.clients = clients;
    }

    @Override public void run() {
        try {
            in  = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), "UTF-8"), true); // autoFlush
            String line;
            while ((line = in.readLine()) != null) {          // null = 상대가 연결을 끊음
                try {
                    handle(Protocol.parse(line));
                } catch (BadMessageException e) {             // 메시지 한 줄의 문제: 알려 주고 연결은 유지
                    System.out.println("[SERVER] " + nickname + " 잘못된 메시지 \"" + line + "\" -> " + e.getMessage());
                    send(Protocol.join(Protocol.ERR, e.getMessage()));
                }
            }
            System.out.println("[SERVER] " + nickname + " 연결 종료 (readLine null) 현재 " + (clients.size() - 1) + "명");
        } catch (IOException e) {                             // 연결 자체의 문제: 이 클라이언트만 정리
            System.out.println("[SERVER] " + nickname + " 통신 오류: " + e.getMessage());
        } finally {
            clients.remove(this);
            rooms.leave(this);                                  // 방에서 제거 + 퇴장 알림 + 방 목록 갱신
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** 메시지 한 줄을 처리한다. 형식이 틀리면 직접 처리하지 않고 호출한 쪽(run)으로 전파한다. */
    private void handle(String[] f) throws BadMessageException {
        switch (f[0]) {
            case Protocol.JOIN:
                nickname = checkNickname(Protocol.need(f, 2)[1]);
                send(Protocol.join(Protocol.SYS, nickname + "님 환영합니다"));
                send(Protocol.join(Protocol.ROOM_LIST, rooms.list()));
                break;
            case Protocol.ROOM_CREATE: rooms.create(f.length > 1 && !f[1].trim().isEmpty() ? f[1].trim() : "방", this); break;
            case Protocol.ROOM_JOIN:   rooms.join(Protocol.intField(f, 1), this); break;
            case Protocol.ROOM_LEAVE:  rooms.leave(this); break;
            case Protocol.ROOM_LIST:   send(Protocol.join(Protocol.ROOM_LIST, rooms.list())); break;
            case Protocol.CHAT:
                Protocol.need(f, 2);
                if (room != null) room.broadcast(Protocol.join(Protocol.CHAT, nickname, f[1]));
                else send(Protocol.join(Protocol.SYS, "먼저 방에 입장하세요"));
                break;
            case Protocol.START: start(f); break;
            case Protocol.INPUT: input(f); break;
            default: throw new BadMessageException("알 수 없는 메시지 종류: \"" + f[0] + "\"");
        }
    }

    /** START 또는 START|theme|mode. 맵과 모드 이름을 먼저 검사하고, 방장인지와 경기 중인지는 Rooms와 Room이 검사한다. */
    private void start(String[] f) throws BadMessageException {
        Game.Theme theme = Game.Theme.VILLAGE;
        Game.Mode mode = Game.Mode.SOLO;
        if (f.length != 1) {
            if (f.length != 3) throw new BadMessageException("START: 필드는 1개 또는 3개여야 하는데 " + f.length + "개를 받음");
            try { theme = Game.Theme.valueOf(f[1]); }      // 언체크 예외를 체크 예외로 바꿔 던진다
            catch (IllegalArgumentException e) { throw new BadMessageException("START: 알 수 없는 맵 \"" + f[1] + "\""); }
            if (f[2].equals(Protocol.TEAM)) mode = Game.Mode.TEAM;
            else if (!f[2].equals(Protocol.FREE)) throw new BadMessageException("START: mode는 FREE 또는 TEAM (\"" + f[2] + "\")");
        }
        rooms.start(this, theme, mode);
    }

    /** INPUT|dir|bomb|needle. 형식은 경기 중이 아니어도 검사하고, 경기 중이 아니면 내용은 버린다. */
    private void input(String[] f) throws BadMessageException {
        if (f.length != 4) throw new BadMessageException("INPUT: 필드는 4개여야 하는데 " + f.length + "개를 받음");
        int dir = Protocol.intField(f, 1), bomb = Protocol.intField(f, 2), needle = Protocol.intField(f, 3);
        if (dir < -1 || dir > 3) throw new BadMessageException("INPUT: dir은 -1~3 이어야 함 (" + dir + ")");
        if ((bomb | needle) >>> 1 != 0) throw new BadMessageException("INPUT: bomb, needle은 0 또는 1");
        Room r = room;
        Match m = r == null ? null : r.match;
        if (m != null) m.input(this, dir, bomb == 1, needle == 1);
    }

    /** 닉네임은 ROOM_STATE에서 ','로 이어 붙여 보내므로 구분 문자가 들어 있으면 받지 않는다. */
    private static String checkNickname(String raw) throws BadMessageException {
        String name = raw.trim();
        if (name.isEmpty()) throw new BadMessageException("JOIN: 닉네임이 비어 있음");
        if (name.length() > 12) throw new BadMessageException("JOIN: 닉네임은 12자 이하");
        if (name.contains(",") || name.contains(";")) throw new BadMessageException("JOIN: 닉네임에 , ; 사용 불가");
        return name;
    }

    /** PrintWriter는 IOException을 밖으로 던지지 않으므로 checkError()로 전송 실패를 직접 확인한다. */
    void send(String msg) {
        if (out == null) return;                             // 접속 직후, 스트림을 만들기 전
        out.println(msg);
        if (out.checkError() && !sendFailed) {
            sendFailed = true;
            System.out.println("[SERVER] " + nickname + " 전송 실패 감지 (checkError) -> 소켓을 닫아 정리");
            try { socket.close(); } catch (IOException ignored) {}   // 서비스 스레드의 readLine이 깨어나 finally로 간다
        }
    }
}
