import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Параметры одного узла на время опыта. Время старта и окончания общее для всей сети. */
record Config(
        String run,
        String algorithm,
        double loss,
        long seed,
        long start,
        long end,
        int interval,
        int fanout,
        int delay,
        boolean failed) {
    static Config parse(String body) {
        String[] p = body.split(",");
        Config c =
                new Config(
                        p[0],
                        p[1],
                        Double.parseDouble(p[2]),
                        Long.parseLong(p[3]),
                        Long.parseLong(p[4]),
                        Long.parseLong(p[5]),
                        Integer.parseInt(p[6]),
                        Integer.parseInt(p[7]),
                        Integer.parseInt(p[8]),
                        Boolean.parseBoolean(p[9]));
        if (!Algorithms.ALGORITHMS.contains(c.algorithm)
                || !Double.isFinite(c.loss)
                || c.loss < 0
                || c.loss > 1
                || c.interval < 1
                || c.fanout < 1
                || c.delay < 0
                || c.end <= c.start) throw new IllegalArgumentException("Invalid config");
        return c;
    }

    String wire() {
        return String.join(
                ",",
                run,
                algorithm,
                "" + loss,
                "" + seed,
                "" + start,
                "" + end,
                "" + interval,
                "" + fanout,
                "" + delay,
                "" + failed);
    }
}
