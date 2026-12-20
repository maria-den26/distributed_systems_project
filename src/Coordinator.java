import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Управляет серией через HTTP. В пересылке экспериментальных пакетов не участвует. */
final class Coordinator {
    static final HttpClient CLIENT =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    static String request(String base, String path, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(15));
        if (body == null) b.GET();
        else b.POST(HttpRequest.BodyPublishers.ofString(body));
        var r = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new IOException(base + ": " + r.body());
        return r.body();
    }

    static void configure(List<String> urls, List<Config> configs) throws Exception {
        try (var workers = Executors.newFixedThreadPool(12)) {
            List<Future<?>> pending = new ArrayList<>();
            for (int i = 0; i < urls.size(); i++) {
                final int j = i;
                pending.add(
                        workers.submit(
                                () -> {
                                    request(urls.get(j), "/config", configs.get(j).wire());
                                    return null;
                                }));
            }
            for (var f : pending) f.get();
        }
    }

    static void sleepUntil(long time) throws InterruptedException {
        long ms;
        while ((ms = time - System.currentTimeMillis()) > 0) Thread.sleep(ms);
    }

    static List<long[]> experiment(
            List<String> urls,
            String algorithm,
            double loss,
            double failure,
            long seed,
            int duration,
            int interval,
            int fanout,
            int delay,
            String run)
            throws Exception {
        List<Integer> candidates = new ArrayList<>();
        for (int i = 1; i < urls.size(); i++) candidates.add(i);
        // Для одного seed все алгоритмы получают одинаковый набор отказавших узлов.
        Collections.shuffle(candidates, new Random(seed));
        Set<Integer> failed =
                new HashSet<>(candidates.subList(0, (int) Math.floor(urls.size() * failure)));
        long start = System.currentTimeMillis() + 3000, end = start + duration;
        List<Config> configs = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++)
            configs.add(
                    new Config(
                            run,
                            algorithm,
                            loss,
                            seed,
                            start,
                            end,
                            interval,
                            fanout,
                            delay,
                            failed.contains(i)));
        configure(urls, configs);
        if (System.currentTimeMillis() >= start)
            throw new IllegalStateException(
                    "Configuration missed start barrier; discard run and increase lead time");
        sleepUntil(end + 100);
        List<long[]> rows = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) {
            long[] raw =
                    Arrays.stream(request(urls.get(i), "/stats", null).split(","))
                            .mapToLong(Long::parseLong)
                            .toArray();
            long[] row = Arrays.copyOf(raw, 10);
            row[8] = failed.contains(i) ? 1 : 0;
            row[9] = start;
            rows.add(row);
        }
        return rows;
    }

    static void run(String[] args) throws Exception {
        String output = args.length > 1 ? args[1] : "/results/runs.csv";
        int repeats = args.length > 2 ? Integer.parseInt(args[2]) : 3;
        int duration = args.length > 3 ? Integer.parseInt(args[3]) : 3000;
        String suite = args.length > 4 ? args[4] : "smoke";
        boolean plan = suite.equals("plan");
        if (repeats < 1
                || duration < 100
                || !Set.of("smoke", "baseline", "full", "plan").contains(suite))
            throw new IllegalArgumentException(
                    "Usage: run OUTPUT REPEATS DURATION_MS smoke|baseline|full");
        int count = Lab.env("NODE_COUNT", 100);
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < count; i++) urls.add("http://node-" + i + ":8080");
        for (String url : urls) {
            boolean ready = false;
            for (int t = 0; t < 30; t++) {
                try {
                    request(url, "/health", null);
                    ready = true;
                    break;
                } catch (Exception e) {
                    Thread.sleep(1000);
                }
            }
            if (!ready) throw new IOException("Not ready: " + url);
        }
        Path path = Path.of(output);
        Files.createDirectories(path.toAbsolutePath().getParent());
        // Сохраняем прежние измерения при повторном запуске с тем же именем.
        try (var summary = Files.newBufferedWriter(path, StandardOpenOption.CREATE_NEW);
                var nodes =
                        Files.newBufferedWriter(
                                Path.of(output.replaceFirst("\\.csv$", "") + "-nodes.csv"),
                                StandardOpenOption.CREATE_NEW)) {
            summary.write(
                    "run,algorithm,nodes,loss,failure,seed,duration_ms,interval_ms,fanout,delay_ms,live,reached,coverage,t50_ms,t90_ms,t99_ms,messages,bytes,received,dropped,duplicates,errors\n");
            nodes.write(
                    "run,node,first_ms,sent,bytes,received,dropped,duplicates,errors,failed,start_epoch_ms\n");
            if (plan) {
                int number = 0;
                for (String line : Files.readAllLines(Path.of(args[5]))) {
                    String[] p = line.split(",");
                    String algorithm = p[0];
                    double loss = Double.parseDouble(p[1]), failure = Double.parseDouble(p[2]);
                    long seed = Long.parseLong(p[3]);
                    int interval = Integer.parseInt(p[4]),
                            fanout = Integer.parseInt(p[5]),
                            delay = Integer.parseInt(p[6]);
                    if (!(failure >= 0 && failure < 1 && loss >= 0 && loss <= 1)
                            || fanout < 1
                            || fanout >= count
                            || interval < 1
                            || delay < 0
                            || !Algorithms.ALGORITHMS.contains(algorithm))
                        throw new IllegalArgumentException(line);
                    String run = String.format(Locale.ROOT, "r%05d", ++number);
                    var rows =
                            experiment(
                                    urls, algorithm, loss, failure, seed, duration, interval,
                                    fanout, delay, run);
                    Statistics.save(
                            summary,
                            nodes,
                            run,
                            algorithm,
                            count,
                            new double[] {loss, failure, delay},
                            seed,
                            duration,
                            interval,
                            fanout,
                            rows);
                }
                return;
            }
            List<double[]> scenarios = new ArrayList<>();
            scenarios.add(new double[] {0, 0, 0});
            if (suite.equals("smoke")) scenarios.add(new double[] {0.1, 0.1, 0});
            if (suite.equals("full")) {
                for (double p : new double[] {0.05, 0.1, 0.3})
                    scenarios.add(new double[] {p, 0, 0});
                for (double f : new double[] {0.1, 0.3}) scenarios.add(new double[] {0, f, 0});
                scenarios.add(new double[] {0.1, 0.1, 0});
                scenarios.add(new double[] {0.3, 0.3, 0});
                for (int d : new int[] {5, 20}) scenarios.add(new double[] {0, 0, d});
            }
            int serial = 0;
            for (double[] scenario : scenarios)
                for (int rep = 0; rep < repeats; rep++) {
                    List<String> order = new ArrayList<>(Algorithms.ALGORITHMS);
                    Collections.shuffle(order, new Random(1000L + rep));
                    for (String algorithm : order) {
                        long seed = 2026120700L + rep;
                        String run = String.format(Locale.ROOT, "r%05d", ++serial);
                        var rows =
                                experiment(
                                        urls,
                                        algorithm,
                                        scenario[0],
                                        scenario[1],
                                        seed,
                                        duration,
                                        100,
                                        3,
                                        (int) scenario[2],
                                        run);
                        Statistics.save(
                                summary, nodes, run, algorithm, count, scenario, seed, duration,
                                100, 3, rows);
                    }
                }
        }
    }
}
