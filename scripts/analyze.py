"""Aggregate completed experiments, retaining non-delivery as a separate outcome."""
import argparse
import csv
import math
from collections import defaultdict
from bisect import bisect_right
from pathlib import Path
from statistics import median

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt


def validate(rows, source):
    """Recompute summary metrics from node-level evidence before plotting."""
    node_path = source.with_name(source.stem + "-nodes.csv")
    with node_path.open(encoding="utf-8") as stream:
        node_rows = list(csv.DictReader(stream))
    by_run = defaultdict(list)
    for node in node_rows:
        by_run[node["run"]].append(node)
    if len({r["run"] for r in rows}) != len(rows) or set(by_run) != {r["run"] for r in rows}:
        raise ValueError("Duplicate or unmatched run identifiers")
    for row in rows:
        evidence = by_run[row["run"]]
        if len(evidence) != int(row["nodes"]) or len({n["node"] for n in evidence}) != len(evidence):
            raise ValueError(f"Missing or duplicate nodes: {row['run']}")
        live = [n for n in evidence if n["failed"] == "0"]
        times = sorted(int(n["first_ms"]) for n in live if n["first_ms"] != "")
        if any(n["first_ms"] != "" or int(n["sent"]) for n in evidence if n["failed"] == "1"):
            raise ValueError("Failed node participated")
        if int(row["live"]) != len(live) or int(row["reached"]) != len(times) or not math.isclose(float(row["coverage"]),len(times)/len(live)):
            raise ValueError("Coverage mismatch")
        if any(t < 0 or t >= int(row["duration_ms"]) for t in times):
            raise ValueError("Timestamp outside observation window")
        for fraction, field in ((.5,"t50_ms"),(.9,"t90_ms"),(.99,"t99_ms")):
            index = math.ceil(len(live)*fraction)-1
            expected = str(times[index]) if index < len(times) else ""
            if row[field] != expected:
                raise ValueError(f"Threshold mismatch: {row['run']} {field}")
        for field, node_field in (("messages","sent"),("bytes","bytes"),("received","received"),("dropped","dropped"),("duplicates","duplicates"),("errors","errors")):
            if int(row[field]) != sum(int(n[node_field]) for n in evidence):
                raise ValueError(f"Counter mismatch: {field}")


def analyze(source: Path, output: Path):
    with source.open(encoding="utf-8") as stream:
        rows = list(csv.DictReader(stream))
    if not rows:
        raise ValueError("No measurements")
    validate(rows, source)
    with source.with_name(source.stem + "-nodes.csv").open(encoding="utf-8") as stream:
        node_rows = list(csv.DictReader(stream))
    delivery_times = defaultdict(list)
    for node in node_rows:
        if node["failed"] == "0" and node["first_ms"] != "":
            delivery_times[node["run"]].append(int(node["first_ms"]))
    for times in delivery_times.values():
        times.sort()
    groups = defaultdict(list)
    dimensions = ("algorithm", "nodes", "loss", "failure", "duration_ms", "interval_ms", "fanout", "delay_ms")
    for row in rows:
        if int(row["errors"]):
            raise ValueError(f"Transport errors in {row['run']}; inspect raw data")
        groups[tuple(row[k] for k in dimensions)].append(row)
    output.mkdir(parents=True, exist_ok=True)
    aggregates = []
    for key, runs in sorted(groups.items()):
        times = [float(r["t99_ms"]) for r in runs if r["t99_ms"] != ""]
        coverage = [float(r["coverage"]) for r in runs]
        messages = [int(r["messages"]) for r in runs]
        item = dict(zip(dimensions, key))
        item.update(repeats=len(runs), reached_t99=len(times),
                    coverage_median=median(coverage), coverage_min=min(coverage), coverage_max=max(coverage),
                    t99_median_ms=median(times) if times else "",
                    t99_min_ms=min(times) if times else "", t99_max_ms=max(times) if times else "",
                    messages_median=median(messages), messages_min=min(messages), messages_max=max(messages))
        aggregates.append(item)
    with (output / "aggregate.csv").open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(aggregates[0]))
        writer.writeheader()
        writer.writerows(aggregates)
    scenarios = defaultdict(list)
    for row in aggregates:
        scenarios[tuple(row[k] for k in dimensions[1:])].append(row)
    for index, (scenario, entries) in enumerate(sorted(scenarios.items())):
        n, loss, failure, duration, interval, fanout, delay = scenario
        fig, axes = plt.subplots(1, 3, figsize=(16, 6), constrained_layout=True)
        labels = [r["algorithm"] for r in entries]
        for ax, field, title in zip(axes, ["coverage_median", "t99_median_ms", "messages_median"],
                                   ["Охват работающих узлов", "t99, мс (успешные опыты)", "Датаграмм за окно наблюдения"]):
            for i, row in enumerate(entries):
                value = row[field]
                if value == "":
                    ax.text(i, 0, "не достигнут", rotation=90, ha="center", va="bottom", color="firebrick")
                else:
                    low, high = {"coverage_median": ("coverage_min", "coverage_max"),
                                 "t99_median_ms": ("t99_min_ms", "t99_max_ms"),
                                 "messages_median": ("messages_min", "messages_max")}[field]
                    ax.bar(i, value, color="#277DA1")
                    ax.errorbar(i, value, yerr=[[value-row[low]], [row[high]-value]], color="black", capsize=4)
                    if field == "t99_median_ms":
                        ax.annotate(f"{row['reached_t99']}/{row['repeats']}", (i,value), xytext=(0,8), textcoords="offset points", ha="center")
            ax.set_xticks(range(len(labels)), labels, rotation=45, ha="right")
            ax.set_xlim(-.6, len(labels)-.4)
            ax.set_title(title)
            ax.grid(axis="y", alpha=.2)
            ax.set_axisbelow(True)
            if field == "coverage_median": ax.set_ylim(0, 1.1)
            else:
                upper_field = "t99_max_ms" if field == "t99_median_ms" else "messages_max"
                ax.set_ylim(0, max([r[upper_field] for r in entries if r[upper_field] != ""] or [1]) * 1.2 or 1)
        fig.suptitle(f"N={n}; потери={loss}; отказы={failure}; задержка={delay} мс; окно={duration} мс\n"
                     f"интервал={interval} мс; fanout={fanout}; столбцы — медиана, усы — минимум–максимум")
        fig.savefig(output / f"scenario-{index}.png", dpi=160)
        fig.savefig(output / f"scenario-{index}.svg")
        plt.close(fig)
        fig, ax = plt.subplots(figsize=(10, 6), constrained_layout=True)
        for entry in entries:
            runs = groups[tuple(entry[k] for k in dimensions)]
            grid = sorted({0, int(duration)} | {t for run in runs for t in delivery_times[run["run"]]})
            samples = [[bisect_right(delivery_times[run["run"]], t) / int(run["live"]) for run in runs] for t in grid]
            line, = ax.step(grid, [median(s) for s in samples], where="post", label=entry["algorithm"])
            ax.fill_between(grid, [min(s) for s in samples], [max(s) for s in samples], step="post", alpha=.12, color=line.get_color())
        ax.set(xlabel="Время от заданного старта, мс", ylabel="Доля информированных узлов", ylim=(0,1.05), xlim=(0,int(duration)),
               title=f"Распространение N={n}, потери={loss}, отказы={failure}, задержка={delay} мс\nМедиана и минимум–максимум по повторам")
        ax.grid(alpha=.2)
        ax.legend(loc="lower right")
        fig.savefig(output / f"dissemination-{index}.png", dpi=160)
        fig.savefig(output / f"dissemination-{index}.svg")
        plt.close(fig)
    print(f"Analyzed {len(rows)} runs, {len(scenarios)} scenarios -> {output}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    analyze(args.csv, args.output or args.csv.parent / args.csv.stem)
