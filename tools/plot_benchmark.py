import csv, sys
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
src, prefix = sys.argv[1], sys.argv[2]
rows = list(csv.DictReader(open(src)))
mp = [float(r["megapixels"]) for r in rows]
click = [float(r["click_ms"]) for r in rows]
themes = {
  "light": dict(bg="#ffffff", fg="#191919", sub="#666666", grid="#e6e6e6", line="#257de0", ref="#9c9c9c"),
  "dark":  dict(bg="#0d1117", fg="#efefef", sub="#9c9c9c", grid="#30363d", line="#338ced", ref="#6e6e6e"),
}
for name, t in themes.items():
    plt.rcParams.update({"font.family": "DejaVu Sans", "font.size": 11})
    fig, ax = plt.subplots(figsize=(8, 4.2), dpi=150)
    fig.patch.set_facecolor(t["bg"]); ax.set_facecolor(t["bg"])
    ax.plot(mp, click, color=t["line"], lw=2, marker="o", ms=7, mec=t["bg"], mew=2, zorder=3)
    for x, y in zip(mp, click):
        if x in (0.1, 1.0, 4.0):
            lbl = f"{y:.0f} ms" if y < 1000 else f"{y/1000:.1f} s"
            off, ha = ((10, -14), "left") if x < 0.5 else ((-8, 9), "right")
            ax.annotate(lbl, (x, y), textcoords="offset points", xytext=off, ha=ha, color=t["fg"], fontsize=10)
    for y, lab in [(100, "100 ms: feels instant"), (1000, "1 s: noticeable wait")]:
        ax.axhline(y, color=t["ref"], lw=1, ls=(0, (4, 3)), zorder=1)
        ax.text(4.12, y, lab, va="center", ha="left", color=t["sub"], fontsize=9)
    ax.set_xlim(0, 4.1); ax.set_ylim(0, max(click) * 1.12)
    ax.set_xlabel("Image size (megapixels)", color=t["sub"])
    ax.set_ylabel("Time per click (ms)", color=t["sub"])
    ax.set_title("Each click reruns Dijkstra over the whole image: cost grows linearly with size",
                 loc="left", color=t["fg"], fontsize=12, pad=12)
    ax.grid(axis="y", color=t["grid"], lw=0.8); ax.set_axisbelow(True)
    for s in ("top", "right", "left"): ax.spines[s].set_visible(False)
    ax.spines["bottom"].set_color(t["grid"])
    ax.tick_params(colors=t["sub"], length=0)
    fig.tight_layout()
    fig.savefig(f"{prefix}-{name}.png", facecolor=t["bg"])
print("ok")
