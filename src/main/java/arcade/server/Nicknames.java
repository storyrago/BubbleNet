package arcade.server;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 접속 중인 사람들의 닉네임. 서비스 스레드 여러 개가 동시에 JOIN을 처리하므로
 * "쓰는 사람이 있는지 확인"과 "내 것으로 등록"을 한 메소드 안에서 잠금을 잡고 한다.
 * 대소문자만 다른 닉네임(Alice, alice)은 화면에서 구분하기 어려우므로 같은 것으로 본다.
 */
public final class Nicknames {
    private final Set<String> used = new HashSet<>();

    /** 아무도 쓰지 않는 닉네임이면 등록하고 true. 이미 쓰는 사람이 있으면 false. */
    public synchronized boolean claim(String name) { return used.add(key(name)); }

    /** 연결이 끝날 때 호출한다. 같은 닉네임으로 다시 접속할 수 있게 된다. */
    public synchronized void release(String name) { used.remove(key(name)); }

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }
}
