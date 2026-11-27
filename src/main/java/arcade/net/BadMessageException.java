package arcade.net;

/**
 * 약속한 형식과 다른 메시지를 받았을 때 발생시키는 예외.
 * Exception을 상속한 체크 예외라서, 메시지를 해석하는 메소드를 호출하는 쪽은
 * catch 하거나 throws로 넘기지 않으면 컴파일되지 않는다.
 */
public class BadMessageException extends Exception {
    public BadMessageException(String message) { super(message); }
}
