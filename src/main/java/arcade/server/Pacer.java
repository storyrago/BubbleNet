package arcade.server;

import java.util.concurrent.locks.LockSupport;

/**
 * 틱 사이의 대기 시간을 정한다. 다음 틱 시각을 주기만큼씩 더해 가므로 틱 하나가 늦어져도 경기 시간은 실제 시간과 어긋나지 않는다.
 * 늦어진 동안의 틱은 쉬지 않고 이어서 실행되고(따라잡기), 호출한 쪽은 await()의 반환값으로 지금 따라잡는 중인지 알 수 있다.
 * 한도(maxLag)보다 더 밀렸으면 따라잡기를 포기하고 기준 시각을 현재로 옮긴다.
 */
public final class Pacer {
    private final long period, maxLag;
    private long next;
    public int catchUps, resets;                    // 쉬지 않고 실행한 틱 수, 기준 시각을 옮긴 횟수

    public Pacer(long periodNanos, long maxLagNanos) {
        period = periodNanos; maxLag = maxLagNanos; next = System.nanoTime();
    }

    /** 다음 틱 시각까지 쉰다. 이미 그 시각이 지나 쉬지 않고 돌아왔으면 true(따라잡는 중). */
    public boolean await() {
        next += period;
        long late = System.nanoTime() - next;
        if (late <= 0) { LockSupport.parkNanos(-late); return false; }
        if (late > maxLag) { next = System.nanoTime(); resets++; return false; }
        catchUps++;
        return true;
    }
}
