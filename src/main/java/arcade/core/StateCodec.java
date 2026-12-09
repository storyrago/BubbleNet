package arcade.core;

import arcade.net.BadMessageException;
import java.io.*;

/**
 * 경기 상태(STATE) 한 장을 UDP 데이터그램 하나에 담기 위한 바이트 배열 변환.
 * 정수는 필요한 크기의 기본 자료형(byte 1, short 2, int 4바이트)으로 쓰고, 시간은 밀리초 단위 short로 줄였다.
 *   머리말 13바이트: magic(1) version(1) 전체길이(2) seq(4) mode(1) theme(1) character(1) state(1) 플레이어 수(1)
 *   시간 4바이트, 칸 195바이트(15x13, 칸마다 1바이트), 플레이어 1명당 22바이트, 풍선 6바이트, 물줄기 4바이트, 결과 문자열
 */
public final class StateCodec {
    public static final int MAGIC = 0xB7, VERSION = 1;
    public static final int MAX_PACKET = 1400;      // 이더넷 MTU 1500 안에 들어가도록 잡은 수신 버퍼 크기

    private StateCodec() {}

    public static byte[] encode(Game g, int seq) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(MAGIC); out.writeByte(VERSION); out.writeShort(0); out.writeInt(seq);
            out.writeByte(g.mode.ordinal()); out.writeByte(g.theme.ordinal());
            out.writeByte(g.players.get(0).character); out.writeByte(g.state.ordinal()); out.writeByte(g.players.size());
            out.writeShort((int) Math.round(g.remaining * 10));              // 0.1초 단위
            out.writeShort(ms(g.countdown));
            for (int y = 0; y < Game.ROWS; y++) for (int x = 0; x < Game.COLS; x++)
                out.writeByte(g.tiles[y][x] | (g.items[y][x] == null ? 0 : g.items[y][x].ordinal() + 1) << 2);
            for (Game.Player p : g.players) {
                out.writeByte(p.x); out.writeByte(p.y); out.writeByte(p.fromX); out.writeByte(p.fromY);
                out.writeByte(p.facing); out.writeByte(p.life.ordinal());
                out.writeByte(p.capacity); out.writeByte(p.power); out.writeByte(p.speed); out.writeByte(p.needles);
                out.writeShort(ms(p.motion)); out.writeShort(ms(p.moveDuration));
                out.writeShort(ms(p.trapped)); out.writeShort(ms(p.invulnerable));
                out.writeFloat((float) p.walk);
            }
            out.writeByte(g.bombs.size());
            for (Game.Bomb b : g.bombs) {
                out.writeByte(b.x); out.writeByte(b.y); out.writeByte(b.owner); out.writeByte(b.power); out.writeShort(ms(b.fuse));
            }
            out.writeByte(g.blasts.size());
            for (Game.Blast b : g.blasts) { out.writeByte(b.x); out.writeByte(b.y); out.writeShort(ms(b.ttl)); }
            out.writeUTF(g.result);
            byte[] data = bytes.toByteArray();
            data[2] = (byte) (data.length >> 8); data[3] = (byte) data.length;   // 전체 길이를 머리말에 기록
            return data;
        } catch (IOException e) {
            throw new UncheckedIOException(e);     // 메모리에 쓰는 것이라 실제로는 일어나지 않는 체크 예외
        }
    }

    /** 머리말만 확인하고 순서 번호를 돌려준다. 잘린 패킷이면 내용을 적용하기 전에 여기서 걸러진다. */
    public static int seq(byte[] data, int length) throws BadMessageException {
        if (length < 13) throw new BadMessageException("STATE: 머리말보다 짧은 패킷 " + length + "바이트");
        if ((data[0] & 0xFF) != MAGIC) throw new BadMessageException("STATE: 약속한 형식이 아님");
        if (data[1] != VERSION) throw new BadMessageException("STATE: 버전이 다름 " + data[1]);
        int declared = (data[2] & 0xFF) << 8 | (data[3] & 0xFF);
        if (declared != length)
            throw new BadMessageException("STATE: 잘린 패킷 (보낸 길이 " + declared + ", 받은 길이 " + length + ")");
        return (data[4] & 0xFF) << 24 | (data[5] & 0xFF) << 16 | (data[6] & 0xFF) << 8 | (data[7] & 0xFF);
    }

    /** 받은 바이트를 화면용 Game 객체에 덮어쓴다. mirror가 null이거나 경기 설정이 다르면 새로 만든다. */
    public static Game decode(byte[] data, int length, Game mirror) throws BadMessageException {
        seq(data, length);
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data, 8, length - 8));
            Game.Mode mode = pick(Game.Mode.values(), in.readUnsignedByte(), "mode");
            Game.Theme theme = pick(Game.Theme.values(), in.readUnsignedByte(), "theme");
            int character = in.readUnsignedByte();
            Game.State state = pick(Game.State.values(), in.readUnsignedByte(), "state");
            int count = in.readUnsignedByte();
            Game g = mirror;
            if (g == null || g.mode != mode || g.theme != theme || g.players.get(0).character != character)
                g = new Game(0, mode, theme, character);
            if (count != g.players.size()) throw new BadMessageException("STATE: 플레이어 수가 다름 " + count);
            g.state = state;
            g.remaining = in.readUnsignedShort() / 10.0;
            g.countdown = in.readUnsignedShort() / 1000.0;
            for (int y = 0; y < Game.ROWS; y++) for (int x = 0; x < Game.COLS; x++) {
                int cell = in.readUnsignedByte(), item = cell >> 2;
                g.tiles[y][x] = cell & 3;
                g.items[y][x] = item == 0 ? null : pick(Game.Item.values(), item - 1, "item");
            }
            for (Game.Player p : g.players) {
                p.x = in.readUnsignedByte(); p.y = in.readUnsignedByte(); p.fromX = in.readUnsignedByte(); p.fromY = in.readUnsignedByte();
                p.facing = in.readUnsignedByte() & 3; p.life = pick(Game.Life.values(), in.readUnsignedByte(), "life");
                p.capacity = in.readUnsignedByte(); p.power = in.readUnsignedByte(); p.speed = in.readUnsignedByte(); p.needles = in.readUnsignedByte();
                p.motion = in.readUnsignedShort() / 1000.0; p.moveDuration = Math.max(.001, in.readUnsignedShort() / 1000.0);
                p.trapped = in.readUnsignedShort() / 1000.0; p.invulnerable = in.readUnsignedShort() / 1000.0;
                p.walk = in.readFloat();
            }
            g.bombs.clear();
            for (int i = in.readUnsignedByte(); i > 0; i--) {
                Game.Bomb b = new Game.Bomb(in.readUnsignedByte(), in.readUnsignedByte(), in.readUnsignedByte(), in.readUnsignedByte());
                b.fuse = in.readUnsignedShort() / 1000.0; g.bombs.add(b);
            }
            g.blasts.clear();
            for (int i = in.readUnsignedByte(); i > 0; i--) {
                Game.Blast b = new Game.Blast(in.readUnsignedByte(), in.readUnsignedByte());
                b.ttl = in.readUnsignedShort() / 1000.0; g.blasts.add(b);
            }
            g.result = in.readUTF();
            return g;
        } catch (IOException e) {                  // EOFException 포함: 길이는 맞는데 내용이 모자란 경우
            throw new BadMessageException("STATE: 내용을 읽는 중 오류 " + e);
        }
    }

    private static int ms(double seconds) { return (int) Math.max(0, Math.min(65535, Math.round(seconds * 1000))); }

    private static <T> T pick(T[] values, int index, String what) throws BadMessageException {
        if (index < 0 || index >= values.length) throw new BadMessageException("STATE: " + what + " 값이 범위 밖 " + index);
        return values[index];
    }
}
