"""Сопоставление серий с разным размером сети без объединения идентификаторов опытов."""
import csv
import sys
from pathlib import Path
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

rows = []
for name in sys.argv[1:]:
    with Path(name).open(encoding='utf-8') as f:
        rows.extend(csv.DictReader(f))
out = Path('results/research-summary')
out.mkdir(exist_ok=True)
with (out / 'aggregate.csv').open('w', newline='', encoding='utf-8') as f:
    w = csv.DictWriter(f, fieldnames=list(rows[0]))
    w.writeheader()
    w.writerows(rows)
for factor, label in [('loss','Вероятность потери'), ('failure','Доля отказавших узлов'), ('fanout','Fanout'), ('nodes','Количество узлов')]:
    selected = [r for r in rows if (factor == 'nodes' or r['nodes']=='100')
                and (factor == 'loss' or float(r['loss'])==0)
                and (factor == 'failure' or float(r['failure'])==0)
                and (factor == 'fanout' or r['fanout']=='3')]
    fig, axes = plt.subplots(1,3,figsize=(16,5),constrained_layout=True)
    for algorithm in sorted({r['algorithm'] for r in selected}):
        group = sorted([r for r in selected if r['algorithm']==algorithm], key=lambda r:float(r[factor]))
        if factor=='fanout' and not algorithm.startswith('gossip'): continue
        for ax, field, title in zip(axes,['coverage_median','t99_median_ms','messages_median'],['Охват работающих узлов','t99, мс (успешные опыты)','Сообщений за 3 секунды']):
            ax.plot([float(r[factor]) for r in group],[float(r[field]) if r[field] else float('nan') for r in group],marker='o',label=algorithm)
            ax.set(xlabel=label,title=title)
            ax.grid(alpha=.25)
    axes[0].set_ylim(0,1.05)
    axes[2].legend(fontsize=8)
    fig.suptitle('Медианы трёх повторов. Пропуски t99 означают недостижение порога.')
    for ext in ['png','svg']: fig.savefig(out/f'{factor}.{ext}',dpi=160)
    plt.close(fig)
