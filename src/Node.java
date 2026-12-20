import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Один участник сети. HTTP управляет опытом, UDP переносит данные и запросы. */
final class Node implements AutoCloseable {
    final int id;
    final InetSocketAddress[] peers;
    final DatagramSocket udp;
    final HttpServer http;
    final ScheduledExecutorService loop = Executors.newSingleThreadScheduledExecutor();
    final ExecutorService httpExecutor = Executors.newFixedThreadPool(2);
    ScheduledFuture<?> ticker;
    Config config;
    Random targets, drops;
    long first = -1, sent, bytes, received, lost, duplicates, errors;

    Node(int id, InetSocketAddress[] peers, int httpPort) throws Exception {
        this.id = id;
        this.peers = peers;
        udp = new DatagramSocket(peers[id].getPort());
        http = HttpServer.create(new InetSocketAddress(httpPort), 16);
        http.setExecutor(httpExecutor);
        http.createContext(
                "/health",
                x -> {
                    byte[] b = "ok".getBytes();
                    x.sendResponseHeaders(200, b.length);
                    x.getResponseBody().write(b);
                    x.close();
                });
        http.createContext(
                "/config",
                x -> {
                    int status = 200;
                    String answer = "ok";
                    try {
                        if (!x.getRequestMethod().equals("POST"))
                            throw new IllegalArgumentException("POST required");
                        Config c =
                                Config.parse(
                                        new String(
                                                x.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8));
                        reset(c);
                    } catch (Exception e) {
                        status = 400;
                        answer = e.toString();
                    }
                    byte[] b = answer.getBytes(StandardCharsets.UTF_8);
                    x.sendResponseHeaders(status, b.length);
                    x.getResponseBody().write(b);
                    x.close();
                });
        http.createContext(
                "/stats",
                x -> {
                    byte[] b = stats().getBytes(StandardCharsets.UTF_8);
                    x.sendResponseHeaders(200, b.length);
                    x.getResponseBody().write(b);
                    x.close();
                });
        http.start();
        Thread receiver = new Thread(this::receive, "udp-" + id);
        receiver.setDaemon(true);
        receiver.start();
    }

    // Смена конфигурации и приём пакета выполняются под одной блокировкой.
    synchronized void reset(Config c) {
        if (ticker != null) ticker.cancel(false);
        config = c;
        targets = new Random(c.seed() + 104729L * id);
        drops = new Random(c.seed() ^ (130363L * (id + 1)));
        first = -1;
        sent = bytes = received = lost = duplicates = errors = 0;
        // Отсчитываем паузу от конца раунда, чтобы после задержки не отправлять серию пакетов
        // подряд.
        ticker =
                loop.scheduleWithFixedDelay(
                        () -> tick(c),
                        Math.max(0, c.start() - System.currentTimeMillis()),
                        c.interval(),
                        TimeUnit.MILLISECONDS);
    }

    boolean active(Config c) {
        long now = System.currentTimeMillis();
        return config == c && !c.failed() && now >= c.start() && now < c.end();
    }

    synchronized void tick(Config c) {
        if (!active(c)) return;
        if (id == 0 && first < 0) learn(c);
        Algorithms.round(c, id, peers.length, first >= 0, targets, this::send);
    }

    void learn(Config c) {
        if (first >= 0) {
            duplicates++;
            return;
        }
        first = System.currentTimeMillis();
        Algorithms.forward(c, id, peers.length, this::send);
    }

    void send(Config c, int peer, String kind) {
        if (!active(c)) return;
        byte[] data = (c.run() + "," + kind + "," + id).getBytes(StandardCharsets.UTF_8);
        try {
            if (peers[peer].isUnresolved())
                peers[peer] =
                        new InetSocketAddress(peers[peer].getHostString(), peers[peer].getPort());
            if (peers[peer].isUnresolved()) throw new IOException("DNS: " + peers[peer]);
            udp.send(new DatagramPacket(data, data.length, peers[peer]));
            sent++;
            bytes += data.length;
        } catch (IOException e) {
            errors++;
        }
    }

    void receive() {
        while (!udp.isClosed()) {
            try {
                byte[] buf = new byte[512];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                udp.receive(p);
                accept(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (!udp.isClosed())
                    synchronized (this) {
                        errors++;
                    }
            }
        }
    }

    synchronized void accept(String wire) {
        Config c = config;
        if (c == null || !active(c)) return;
        String[] p = wire.split(",");
        if (p.length != 3 || !p[0].equals(c.run())) return;
        int sender;
        try {
            sender = Integer.parseInt(p[2]);
        } catch (NumberFormatException e) {
            return;
        }
        if (sender < 0 || sender >= peers.length || !(p[1].equals("DATA") || p[1].equals("PULL")))
            return;
        received++;
        if (drops.nextDouble() < c.loss()) {
            lost++;
            return;
        }
        if (c.delay() == 0) deliver(c, p[1], sender);
        else loop.schedule(() -> deliver(c, p[1], sender), c.delay(), TimeUnit.MILLISECONDS);
    }

    // Отложенная доставка могла пережить смену опыта. Проверяем объект конфигурации повторно.
    synchronized void deliver(Config c, String kind, int sender) {
        if (!active(c)) return;
        if (kind.equals("DATA")) learn(c);
        else if (first >= 0) send(c, sender, "DATA");
    }

    synchronized String stats() {
        return String.join(
                ",",
                "" + id,
                "" + first,
                "" + sent,
                "" + bytes,
                "" + received,
                "" + lost,
                "" + duplicates,
                "" + errors);
    }

    public void close() {
        http.stop(0);
        udp.close();
        loop.shutdownNow();
        httpExecutor.shutdownNow();
    }
}
