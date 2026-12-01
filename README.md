<h1 align="center">Intelligent Scissors</h1>

<p align="center">
  <b>Click a few points, get a pixel-accurate cut-out.</b><br>
  A dependency-free Java Swing implementation of the Live-Wire segmentation algorithm.
</p>

<p align="center">
  <a href="https://github.com/YihangHu2004/Intelligent-Scissors/actions/workflows/build.yml"><img src="https://github.com/YihangHu2004/Intelligent-Scissors/actions/workflows/build.yml/badge.svg" alt="build"></a>
  <img src="https://img.shields.io/badge/Java-8%2B-ED8B00?logo=openjdk&logoColor=white" alt="Java 8+">
  <img src="https://img.shields.io/badge/dependencies-none-brightgreen" alt="no dependencies">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT"></a>
</p>

<p align="center">
  <img src="docs/assets/demo.gif" width="600" alt="Live-wire tracing an espresso cup and saucer: the cursor sweeps roughly between clicks, the contour snaps to the saucer's edge, and the cut-out appears on a transparent background">
</p>

You drop a seed on an object's edge and move the mouse. The path from the seed to the cursor is the
cheapest route through the image, and cheap means *along strong edges*, so the wire hugs the boundary
by itself. Click to lock a segment and keep going. Close the loop and you get the object as a transparent PNG.

## Quick start

Requires a JDK 8 or newer. No build tool, no libraries.

```bash
git clone https://github.com/YihangHu2004/Intelligent-Scissors.git
cd Intelligent-Scissors
./run.sh            # compiles into out/ and opens the image picker
```

On Windows, or without the script:

```bash
mkdir out
javac -encoding UTF-8 -d out src/project/*.java
java -cp out project.IntelligentScissors
```

`./run.sh --jar` builds a double-clickable `out/IntelligentScissors.jar`. CI also uploads one on every push.

## How it works

<p align="center">
  <img src="docs/assets/pipeline.jpg" alt="Left: Sobel gradient map of the espresso photo, where edges are bright. Middle: the traced contour with yellow seed points. Right: the extracted cup and saucer on a transparent background.">
</p>
<p align="center"><sub>Sobel edge strength → shortest path between seeds → polygon fill to a transparent PNG</sub></p>

1. **Edge map.** A 3×3 Sobel filter gives each pixel an edge strength $G = \sqrt{G_x^2 + G_y^2}$ (left).
2. **Cost graph.** Every pixel is a node connected to its 8 neighbours. Stepping between two pixels costs
   $\frac{1}{1 + \frac{G(p)+G(q)}{2}}$, times $\sqrt{2}$ for a diagonal step, so crossing a strong edge is cheap.
3. **Live wire.** Dijkstra runs once from each new seed and stores a parent pointer for every pixel.
   Each mouse move then only walks those pointers back from the cursor, which is fast enough to redraw on every move (middle).
4. **Cut-out.** The locked segments form a closed polygon. Pixels inside it are copied into an ARGB image
   and everything else is transparent (right).

Strongest edge isn't always the edge you mean. The saucer's bright inner rim has more contrast than its dark
outer lip against the shadow, so on the lower-left the wire kept sliding inward until a few more seeds pinned it
to the outer edge. Cursor snapping also helps here.

## More examples

<p align="center">
  <img src="docs/assets/gallery.jpg" alt="Three results, contour on top and cut-out below: an espresso cup with saucer and spoon, a close-up of a cat's eye, and an astronaut's head and hair">
</p>

| | Seeds | What it shows |
|---|---|---|
| **Espresso** | 15 | Long, smooth boundary with a spoon sticking out. Clean result. |
| **Cat's eye** (cropped) | 8 | Soft edges. Where fur meets the eye the edge is fuzzy, so the contour gets jagged. A hard polygon mask can't feather, and that's the method's real limit. |
| **Astronaut** (cropped) | 10 | Hair against a plain background traces well. The chin follows the shadow line into the collar. |

All three are real photographs from scikit-image's sample data, traced by the real `ImagePanel`
(see *Regenerating the demo assets* below).

## Performance

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/perf-dark.png">
    <img src="docs/assets/perf-light.png" width="720" alt="Line chart: time per click grows linearly with image size, 31 ms at 0.1 MP, 376 ms at 1 MP, 1.7 s at 4 MP. The 100 ms instant threshold is crossed at about 0.3 MP.">
  </picture>
</p>

Measured on an Apple M5 with JDK 27, using the espresso photo resized to each size
(median of repeated runs, see `tools/Benchmark.java`):

| Image size | Pixels | Open image (Sobel) | **Each click** (Dijkstra) | Each mouse move (path walk) | Memory held |
|---|---|---:|---:|---:|---:|
| 0.1 MP | 387×258 | 7 ms | **31 ms** | 0.006 ms | 3 MB |
| 0.25 MP | 612×408 | 11 ms | **85 ms** | 0.006 ms | 6 MB |
| 0.5 MP | 866×577 | 22 ms | **181 ms** | 0.007 ms | 11 MB |
| 1 MP | 1224×816 | 43 ms | **376 ms** | 0.009 ms | 23 MB |
| 2 MP | 1733×1155 | 85 ms | **799 ms** | 0.014 ms | 46 MB |
| 4 MP | 2450×1633 | 166 ms | **1.74 s** | 0.026 ms | 93 MB |

What the numbers say:

- **Moving the mouse is essentially free.** Walking the parent pointers takes microseconds even at 4 MP,
  so the live wire keeps up with the cursor at any size.
- **Clicks are the bottleneck.** Each click reruns Dijkstra over every pixel, costing about 0.4 s per megapixel.
  It stays under the 100 ms "instant" threshold only up to about 0.25 MP, and it runs on the UI thread, so the window freezes meanwhile.
- **Memory is about 24 bytes per pixel** (8 B gradient + 8 B distance + 2 × 4 B parent pointers), linear and predictable.

The obvious fix: run Dijkstra on a worker thread, and stop expanding once the frontier passes the cursor
(or limit it to a band around the cursor). That should make most clicks much cheaper than a full pass (not implemented or measured yet).

### Interaction extras

| Feature | What it does | Knob |
|---|---|---|
| **Cursor snapping** | The target jumps to the strongest edge pixel within a radius of the cursor, so you don't need to aim precisely | slider, `0`–`10` px (`0` = off) |
| **Boundary freezing** | Every 200 ms the live wire is sampled. When a new sample shares ≥ 40 pixels with an earlier one that is > 100 px away, the shared part is promoted to a seed automatically | `INTERVAL`, `overlapThreshold`, `minDistance` in `ImagePanel` |
| **Stop dialog** | Right-click → *Yes* saves the last cut-out and exits, *No* exits, *Cancel* resumes | |

## Controls

| Action | Effect |
|---|---|
| Left click | Place the first seed, or lock the current segment |
| Move mouse | Preview the live wire (red) from the last seed |
| Click within 5 px of the first seed | Close the contour, preview the cut-out, offer to save it as PNG |
| Slider | Cursor snap radius |
| Right click | Stop dialog |

## Project layout

```text
src/project/
  IntelligentScissors.java   entry point: image picker, window, snap slider
  ImagePanel.java            interaction, Dijkstra, rendering, boundary freezing, extraction
  GradientCalculator.java    Sobel gradient magnitude
  PROJECT_ANALYSIS.md        longer technical write-up
tools/
  DemoRecorder.java          drives the real ImagePanel headlessly; produces the demo assets and the CI smoke test
  Benchmark.java             timing and memory across image sizes -> CSV
  seeds/*.txt                seed points used for each sample photo
  make_gif.py, plot_benchmark.py   GIF assembly and chart (Python + Pillow / matplotlib)
docs/samples/                sample photos (scikit-image data, CC0 / public domain)
docs/assets/                 demo.gif, pipeline.jpg, gallery.jpg, perf-*.png, benchmark.csv
```

<details>
<summary><b>Regenerating the demo assets and benchmark</b></summary>

The frames come from the real `ImagePanel`, driven by synthetic mouse events. The recorder clicks each seed in
`tools/seeds/<photo>.txt` and sweeps the cursor roughly toward the next one with a little wobble, the way a hand
moves. Cursor snapping (radius 5) pulls it back onto the edge.

```bash
mkdir -p out
javac -encoding UTF-8 -d out src/project/*.java tools/DemoRecorder.java tools/Benchmark.java
java -Djava.awt.headless=true -cp out DemoRecorder docs/samples/coffee.png tools/seeds/coffee.txt rec
python3 tools/make_gif.py rec/frames docs/assets/demo.gif

java -Xmx6g -Djava.awt.headless=true -cp out Benchmark docs/samples/coffee.png docs/assets/benchmark.csv
python3 tools/plot_benchmark.py docs/assets/benchmark.csv docs/assets/perf
```

The recorder stops the boundary-freezing timer so the recording comes out the same every time. Expect one harmless
`HeadlessException` from the cut-out preview window.
</details>

## Limitations and roadmap

- Each click runs a full-image Dijkstra on the UI thread, which takes about 0.4 s per megapixel (see [Performance](#performance)).
- About 24 bytes of memory per pixel.
- No undo yet: a stray click means starting over.
- The cut-out is a hard polygon mask, with no feathering or alpha matting.
- Planned: undo/reset, mask-only export, unit tests for the cost function and path reconstruction.

## License

Code: [MIT](LICENSE) © Yihang Hu.
Sample photos in `docs/samples/` come from [scikit-image](https://github.com/scikit-image/scikit-image):
*coffee* (Rachel Michetti, courtesy of Pikolo Espresso Bar, CC0), *chelsea* (Stefan van der Walt, CC0),
*astronaut* (NASA, public domain).
