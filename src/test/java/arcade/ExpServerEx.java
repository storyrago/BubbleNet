package arcade;

import arcade.server.GameServer;
import java.io.*;
import java.net.*;

/** 11주차 실험(서버): 잘못된 메시지, 포트 중복, 끊어진 상대에게 전송. 실행: java -cp build/classes arcade.ExpServerEx */
public class ExpServerEx {
    static volatile String uncaught = "-";
    public static void main(String[] a) throws Exception {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { uncaught = t.getName() + " <- " + e; if (t.getName().equals("main")) e.printStackTrace(); });
        Thread s = new Thread(() -> GameServer.main(new String[]{"5601"}));
        s.setDaemon(true); s.start(); Thread.sleep(400);
        System.out.println("[A] 잘못된 메시지를 보낸 뒤 연결이 살아 있는가");
        for (String bad : new String[]{"ROOM_JOIN", "ROOM_JOIN|abc", "ROOM_JOIN|999", "", "HELLO", "CHAT"}) {
            uncaught = "-";
            try (Socket c = new Socket("localhost", 5601)) {
                c.setSoTimeout(700);
                BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                PrintWriter out = new PrintWriter(new OutputStreamWriter(c.getOutputStream(), "UTF-8"), true);
                out.println("JOIN|tester"); in.readLine(); in.readLine();
                out.println(bad); out.println("ROOM_LIST");
                String reply = "", line;
                try { while ((line = in.readLine()) != null) reply += "[" + line + "]"; reply += " -> 서버가 연결을 끊음(readLine null)"; }
                catch (SocketTimeoutException e) { reply += " -> 연결 유지"; }
                Thread.sleep(100);
                System.out.printf("  보낸 줄 %-16s 응답 %s%n     서버 스레드 예외: %s%n", "\"" + bad + "\"", reply, uncaught);
            }
        }
        System.out.println("[A2] 닉네임 검사");
        for (String nick : new String[]{"", "a,b", "abcdefghijklmnop", "cheon"}) {
            try (Socket c = new Socket("localhost", 5601)) {
                BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                PrintWriter out = new PrintWriter(new OutputStreamWriter(c.getOutputStream(), "UTF-8"), true);
                out.println("JOIN|" + nick);
                System.out.printf("  JOIN|%-18s 응답 [%s]%n", nick, in.readLine());
            }
        }
        Thread.sleep(200);
        System.out.println("[B] 같은 포트로 서버를 한 번 더 실행");
        GameServer.main(new String[]{"5601"});
        GameServer.main(new String[]{"오오"});

        System.out.println("[C] 끊어진 상대에게 PrintWriter로 보내면 예외가 나는가");
        try (ServerSocket ss = new ServerSocket(5602)) {
            Socket c = new Socket("localhost", 5602); Socket peer = ss.accept();
            PrintWriter out = new PrintWriter(new OutputStreamWriter(peer.getOutputStream(), "UTF-8"), true);
            c.setSoLinger(true, 0); c.close(); Thread.sleep(200);
            int thrown = 0;
            for (int i = 0; i < 5; i++) { try { out.println("CHAT|x|hello"); } catch (Exception e) { thrown++; } Thread.sleep(50); }
            System.out.println("  println 5회, 잡힌 예외 " + thrown + "개, checkError()=" + out.checkError());
            try { OutputStream raw = peer.getOutputStream(); raw.write("x\n".getBytes()); raw.flush(); System.out.println("  OutputStream.write: 예외 없음"); }
            catch (IOException e) { System.out.println("  OutputStream.write: " + e); }
        }
        System.out.println("[C2] 방에 2명이 있을 때 한 명이 응답 없이 사라진 경우 (RST)");
        Socket x = new Socket("localhost", 5601), y = new Socket("localhost", 5601);
        PrintWriter xo = new PrintWriter(new OutputStreamWriter(x.getOutputStream(), "UTF-8"), true);
        PrintWriter yo = new PrintWriter(new OutputStreamWriter(y.getOutputStream(), "UTF-8"), true);
        BufferedReader xi = new BufferedReader(new InputStreamReader(x.getInputStream(), "UTF-8"));
        xo.println("JOIN|stay"); xo.println("ROOM_CREATE|r"); Thread.sleep(150);
        yo.println("JOIN|gone"); yo.println("ROOM_JOIN|1"); Thread.sleep(150);
        y.setSoLinger(true, 0); y.close(); Thread.sleep(300);
        x.setSoTimeout(600);
        String all = "", line;
        try { while ((line = xi.readLine()) != null) all += "[" + line + "]"; } catch (SocketTimeoutException e) { }
        System.out.println("  남은 사람이 받은 줄: " + all);
        System.exit(0);
    }
}
