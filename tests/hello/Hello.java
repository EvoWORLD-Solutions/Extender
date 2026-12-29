import java.util.*;
public class Hello {
    static int fib(int n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); }
    static double loop(int n) { double s = 0; for (int i = 1; i < n; i++) s += Math.sqrt(i) / i; return s; }
    public static void main(String[] a) throws Exception {
        System.out.println("Hello from " + System.getProperty("java.vm.name") + " " + System.getProperty("java.vm.version")
            + " on kernel " + System.getProperty("os.version") + " " + System.getProperty("os.arch"));
        Map<String, Integer> m = new TreeMap<>();
        for (String s : "a b a c b a".split(" ")) m.merge(s, 1, Integer::sum);
        System.out.println("collections+lambda " + m);
        Thread[] t = new Thread[8]; final int[] c = {0};
        for (int i = 0; i < 8; i++) { t[i] = new Thread(() -> { for (int k = 0; k < 10000; k++) synchronized (c) { c[0]++; } }); t[i].start(); }
        for (Thread x : t) x.join();
        System.out.println("threads " + c[0] + (c[0] == 80000 ? " ok" : " WRONG"));
        byte[][] g = new byte[64][]; for (int i = 0; i < 2000; i++) g[i % 64] = new byte[65536];
        System.gc(); System.out.println("gc ok");
        int n = a.length > 0 ? Integer.parseInt(a[0]) : 27;
        for (int r = 0; r < 3; r++) {
            long t0 = System.nanoTime(); int f = fib(n); long t1 = System.nanoTime(); double d = loop(1000000); long t2 = System.nanoTime();
            System.out.println("round " + r + ": fib(" + n + ")=" + f + " " + (t1 - t0) / 1000 + " us, loop " + (t2 - t1) / 1000 + " us");
        }
        System.out.println("HELLO_DONE");
    }
}
