package arcade.net;

/** 한 줄 = 메시지 하나. 첫 필드는 종류, 나머지는 '|'로 구분한 인자. */
public final class Protocol {
    public static final int PORT = 5555;                    // TCP: 접속, 방, 채팅
    public static final int UDP_PORT = 5556;                // UDP: 경기 상태(STATE)
    public static final String SEP = "|";

    public static final String JOIN = "JOIN";               // JOIN|닉네임. 접속 후 첫 메시지. 다른 접속이 쓰고 있는 닉네임이면 ERR로 거절
    public static final String ROOM_CREATE = "ROOM_CREATE"; // ROOM_CREATE|방이름
    public static final String ROOM_JOIN = "ROOM_JOIN";     // ROOM_JOIN|방번호
    public static final String ROOM_LEAVE = "ROOM_LEAVE";   // ROOM_LEAVE
    public static final String ROOM_LIST = "ROOM_LIST";     // ROOM_LIST|번호,이름,인원;...
    public static final String ROOM_STATE = "ROOM_STATE";   // ROOM_STATE|방번호|닉1,닉2,...|host|자리1,자리2,...
                                                            // 첫 번째 닉이 방장. host는 받는 사람이 방장이면 1, 아니면 0
                                                            // 자리 목록은 닉 목록과 같은 순서. 값은 경기에서의 자리 번호(0~3)
    public static final String ROOM_SET = "ROOM_SET";       // ROOM_SET|theme|mode  방장 -> 서버: 방 설정을 바꾼다
                                                            //                      서버 -> 방 전원: 바뀐 설정. 입장한 사람에게도 보낸다
    public static final String SEAT = "SEAT";               // SEAT|자리(0~3)  빈 자리로 옮긴다. 팀전은 자리 0,1 대 자리 2,3
    public static final String CHAT = "CHAT";               // CHAT|내용 / CHAT|닉네임|내용
    public static final String SYS = "SYS";                 // SYS|안내문
    public static final String ERR = "ERR";                 // ERR|형식이 틀린 이유 (연결은 유지)

    // ---- 경기. TCP로 보내는 것: START, INPUT, RESULT / UDP로 보내는 것: HELLO, STATE ----
    // START 또는 START|theme|mode        클라이언트 -> 서버. 방장만 가능. 방 인원 1~4명, 빈 자리는 AI
    //                                    theme은 Game.Theme 이름, mode는 FREE(개인전) 또는 TEAM(자리 0,1 대 자리 2,3)
    //                                    인자가 없으면 방 설정(ROOM_SET으로 정한 값, 처음에는 VILLAGE, FREE)으로 시작
    // START|seed|theme|udpPort|slot|token|닉0,닉1,닉2,닉3|mode
    //                                    서버 -> 방 전원. slot은 받는 사람의 자리(0~3), AI 자리의 닉은 빈 문자열
    //                                    token은 UDP 등록용 문자열
    public static final String START = "START";
    // INPUT|dir|bomb|needle              클라이언트 -> 서버. 눌린 키 상태가 바뀔 때만 보낸다
    //                                    dir: -1(없음) 0(아래) 1(왼쪽) 2(오른쪽) 3(위) = Game.DIR 순서, bomb/needle: 0 또는 1
    public static final String INPUT = "INPUT";
    // RESULT|winner|안내문               서버 -> 방 전원. winner는 이긴 팀 번호(개인전은 자리 번호와 같다), 승자가 없으면 -1
    //                                    이후 방은 대기 상태로 돌아간다
    public static final String RESULT = "RESULT";
    // UDP HELLO|token                    클라이언트 -> 서버 udpPort. 경기 중 1초마다. 서버는 token으로 방과 자리를 찾아 주소를 기억
    // UDP STATE                          서버 -> 클라이언트. StateCodec.encode() 바이트, 초당 20회

    public static final String HELLO = "HELLO";             // UDP: 상태를 보내 달라는 요청 겸 생존 신호
    public static final String BYE = "BYE";                 // UDP: 그만 보내 달라는 요청. 대전에서는 BYE|token
    public static final String FREE = "FREE", TEAM = "TEAM"; // START의 mode 값

    private Protocol() {}

    /** split은 정규식을 받으므로 '|'를 이스케이프하고, 빈 마지막 필드도 유지한다(-1). */
    public static String[] parse(String line) { return line.split("\\|", -1); }

    public static String join(String... fields) { return String.join(SEP, fields); }

    /** 필드가 count개보다 적으면 체크 예외를 발생시킨다. f[1], f[2]를 읽기 전에 호출한다. */
    public static String[] need(String[] f, int count) throws BadMessageException {
        if (f.length < count)
            throw new BadMessageException(f[0] + ": 필드 " + count + "개가 필요한데 " + f.length + "개를 받음");
        return f;
    }

    /** i번째 필드를 정수로 읽는다. 언체크 예외인 NumberFormatException을 체크 예외로 바꿔 던진다. */
    public static int intField(String[] f, int i) throws BadMessageException {
        need(f, i + 1);
        try { return Integer.parseInt(f[i].trim()); }
        catch (NumberFormatException e) { throw new BadMessageException(f[0] + ": 숫자가 아님 \"" + f[i] + "\""); }
    }
}
