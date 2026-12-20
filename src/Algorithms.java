import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Правила выбора адресатов. Транспорт и статистика остаются у узла. */
final class Algorithms {
    static final List<String> ALGORITHMS =
            List.of(
                    "unicast-chain",
                    "multicast-tree",
                    "broadcast",
                    "gossip-push",
                    "gossip-pull",
                    "gossip-push-pull");

    interface Sender {
        void send(Config config, int peer, String kind);
    }

    // Для дерева нумерация в ширину позволяет вычислить детей без таблицы маршрутов.
    static void forward(Config c, int id, int size, Sender sender) {
        switch (c.algorithm()) {
            case "unicast-chain" -> {
                if (id + 1 < size) sender.send(c, id + 1, "DATA");
            }
            case "multicast-tree" -> {
                for (int p = id * c.fanout() + 1;
                     p <= id * c.fanout() + c.fanout() && p < size;
                     p++) sender.send(c, p, "DATA");
            }
            case "broadcast" -> {
                if (id == 0) for (int p = 1; p < size; p++) sender.send(c, p, "DATA");
            }
        }
    }

    // В одном раунде сосед может быть выбран только один раз.
    static void round(Config c, int id, int size, boolean informed, Random targets, Sender sender) {
        if (!c.algorithm().startsWith("gossip")) return;
        HashSet<Integer> selected = new HashSet<>();
        while (selected.size() < Math.min(c.fanout(), size - 1)) {
            int p = targets.nextInt(size);
            if (p == id || !selected.add(p)) continue;
            switch (c.algorithm()) {
                case "gossip-push" -> {
                    if (informed) sender.send(c, p, "DATA");
                }
                case "gossip-pull" -> {
                    if (!informed) sender.send(c, p, "PULL");
                }
                case "gossip-push-pull" -> {
                    if (informed) sender.send(c, p, "DATA");
                    else sender.send(c, p, "PULL");
                }
            }
        }
    }

}
