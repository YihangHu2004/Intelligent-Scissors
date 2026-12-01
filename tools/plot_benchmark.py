"""Before/after chart for README: time from a click until the live wire reaches a
cursor 100 px away. Usage: plot_benchmark.py before.csv after.csv out_prefix"""
import csv, sys
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

before_csv, after_csv, prefix = sys.argv[1:4]
def load(p):
    rows = list(csv.DictReader(open(p)))
    return [float(r["megapixels"]) for r in rows], [float(r["wire100_ms"]) for r in rows]
mp_b, before = load(before_csv)
mp_a, after = load(after_csv)

themes = {
    "light": dict(bg="#ffffff", fg="#191919", sub="#666666", grid="#e6e6e6", after="#257de0", before="#f47230", ref="#9c9c9c"),
    "dark":  dict(bg="#0d1117", fg="#efefef", sub="#9c9c9c", grid="#30363d", after="#338ced", before="#e76624", ref="#6e6e6e"),
}
fmt = lambda v: f"{v:.0f} ms" if v < 1000 else f"{v/1000:.1f} s"
for name, t in themes.items():
    plt.rcParams.update({"font.family": "DejaVu Sans", "font.size": 11})
    fig, ax = plt.subplots(figsize=(8, 4.2), dpi=150)
    fig.patch.set_facecolor(t["bg"]); ax.set_facecolor(t["bg"])
    for xs, ys, col, lab in ((mp_b, before, t["before"], "Before: full Dijkstra on every click"),
                             (mp_a, after, t["after"], "After: lazy Dijkstra, stops at the cursor")):
        ax.plot(xs, ys, color=col, lw=2, marker="o", ms=7, mec=t["bg"], mew=2, zorder=3, label=lab)
        ax.annotate(fmt(ys[-1]), (xs[-1], ys[-1]), textcoords="offset points", xytext=(-8, 9), ha="right",
                    color=t["fg"], fontsize=10)
    ax.axhline(100, color=t["ref"], lw=1, ls=(0, (4, 3)), zorder=1)
    ax.text(4.12, 100, "100 ms: feels instant", va="center", ha="left", color=t["sub"], fontsize=9)
    ax.set_xlim(0, 4.1); ax.set_ylim(0, max(before) * 1.12)
    ax.set_xlabel("Image size (megapixels)", color=t["sub"])
    ax.set_ylabel("Click → wire at 100 px (ms)", color=t["sub"])
    ax.set_title("Time from a click until the live wire reaches a cursor 100 px away",
                 loc="left", color=t["fg"], fontsize=12, pad=12)
    leg = ax.legend(loc="upper left", frameon=False, labelcolor=t["fg"], fontsize=10)
    ax.grid(axis="y", color=t["grid"], lw=0.8); ax.set_axisbelow(True)
    for s in ("top", "right", "left"): ax.spines[s].set_visible(False)
    ax.spines["bottom"].set_color(t["grid"])
    ax.tick_params(colors=t["sub"], length=0)
    fig.tight_layout()
    fig.savefig(f"{prefix}-{name}.png", facecolor=t["bg"])
print("ok")
