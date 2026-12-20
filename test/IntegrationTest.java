import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Проверка алгоритмов через реальные локальные сокеты без запуска кластера. */
final class IntegrationTest {
    public static void main(String[] args) throws Exception {
        test();
    }

    static void test() throws Exception {
        int count = 8;
        InetSocketAddress[] peers = new InetSocketAddress[count];
        List<String> urls = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            peers[i] = new InetSocketAddress("127.0.0.1", 19000 + i);
            urls.add("http://127.0.0.1:" + (18000 + i));
        }
        try {
            for (int i = 0; i < count; i++) nodes.add(new Node(i, peers, 18000 + i));
            for (String a : Algorithms.ALGORITHMS) {
                var rows = Coordinator.experiment(urls, a, 0, 0, 42, 1200, 30, 3, 0, "test-" + a);
                if (rows.stream().anyMatch(r -> r[1] < 0))
                    throw new AssertionError("Incomplete: " + a);
                if (!a.startsWith("gossip")
                        && rows.stream().mapToLong(r -> r[2]).sum() != count - 1)
                    throw new AssertionError("Unexpected sends: " + a);
                if (rows.stream().anyMatch(r -> r[7] != 0))
                    throw new AssertionError("Network errors: " + a);
                System.out.println("PASS full delivery: " + a);
            }
            var rows = Coordinator.experiment(urls, "gossip-push", 1, 0, 42, 300, 30, 3, 0, "loss");
            if (rows.stream().filter(r -> r[1] >= 0).count() != 1)
                throw new AssertionError("100% loss");
            rows =
                    Coordinator.experiment(
                            urls, "gossip-push-pull", .1, .25, 42, 1200, 30, 3, 0, "failure");
            if (rows.stream().anyMatch(r -> r[8] == 1 && (r[1] >= 0 || r[2] > 0))
                    || rows.stream().filter(r -> r[8] == 0).anyMatch(r -> r[1] < 0))
                throw new AssertionError("Failures");
            Config fresh =
                    new Config(
                            "fresh",
                            "broadcast",
                            0,
                            42,
                            System.currentTimeMillis(),
                            System.currentTimeMillis() + 1000,
                            30,
                            3,
                            0,
                            false);
            nodes.get(1).reset(fresh);
            nodes.get(1).accept("old,DATA,0");
            if (nodes.get(1).first >= 0) throw new AssertionError("Stale packet accepted");
            Config delayed =
                    new Config(
                            "delayed",
                            "broadcast",
                            0,
                            42,
                            System.currentTimeMillis(),
                            System.currentTimeMillis() + 1000,
                            30,
                            3,
                            100,
                            false);
            nodes.get(1).reset(delayed);
            nodes.get(1).accept("delayed,DATA,0");
            if (nodes.get(1).first >= 0) throw new AssertionError("Delay ignored");
            Thread.sleep(150);
            if (nodes.get(1).first < 0) throw new AssertionError("Delayed delivery missing");
            System.out.println("PASS loss, failures, stale-run isolation, delayed delivery");
        } finally {
            for (Node n : nodes) n.close();
        }
    }
}
