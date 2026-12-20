import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Точка входа образа Docker. Роль процесса определяется первым аргументом. */
public final class Lab {
    static int env(String key, int fallback) {
        return Integer.parseInt(System.getenv().getOrDefault(key, "" + fallback));
    }

    public static void main(String[] args) throws Exception {
        switch (args.length == 0 ? "node" : args[0]) {
            case "node" -> {
                int id = env("NODE_ID", 0), count = env("NODE_COUNT", 100);
                InetSocketAddress[] peers = new InetSocketAddress[count];
                // Имена соседей разрешаем при отправке, когда Compose уже создал все узлы.
                for (int i = 0; i < count; i++)
                    peers[i] = InetSocketAddress.createUnresolved("node-" + i, 9000);
                new Node(id, peers, 8080);
                System.out.println("Ready node " + id + " / " + count);
            }
            case "run" -> Coordinator.run(args);
            default -> throw new IllegalArgumentException("Use node or run");
        }
    }
}
