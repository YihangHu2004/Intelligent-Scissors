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

<p align="center">
  <img src="docs/assets/app.jpg" width="820" alt="The app window in dark mode: a toolbar with undo, reset, zoom, Open and Save cut-out; the espresso photo zoomed to 163% with a teal contour and white seed dots around the cup and saucer, the background dimmed outside it; a sidebar showing Closed with 15 seeds, cursor snap, auto-seeding and edge-map switches, and a cut-out preview on a checkerboard with a Save as PNG button">
</p>

## Quick start

Requires a JDK 8 or newer. No build tool, no libraries.

```bash
git clone https://github.com/YihangHu2004/Intelligent-Scissors.git
cd Intelligent-Scissors
./run.sh                          # compiles into out/ and opens the window (drop an image or pick a sample)
./run.sh docs/samples/coffee.png  # or open a photo directly
```

On Windows, or without the script:

```bash
mkdir out
javac -encoding UTF-8 -d out src/project/*.java
java -cp out project.IntelligentScissors [photo.png]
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
3. **Live wire.** Each seed starts a Dijkstra search, but a *lazy* one: it settles pixels in order of distance
   only until the pixel under the cursor is final, then pauses. The next mouse move resumes it. Since Dijkstra settles
   pixels in distance order, the result is exactly as short as a full pass. The path itself is the chain of parent
   pointers walked back from the cursor (middle). The search runs on a background thread, so the window stays
   responsive however far the cursor reaches.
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
    <img src="docs/assets/perf-light.png" width="720" alt="Line chart, before versus after: time from a click until the live wire reaches a cursor 100 px away. Before grows linearly to 1.7 s at 4 MP. After stays between 9 and 73 ms at every size, under the 100 ms instant threshold.">
  </picture>
</p>

Every click used to run Dijkstra over the whole image before the wire could appear. That took about 0.4 s per
megapixel, on the UI thread. Now a click only resets the search, and each mouse move searches just as far as the
cursor needs. Paths are unchanged: `tests/PathCorrectnessTest.java` checks thousands of them against a textbook
Dijkstra.

Measured on an Apple M5 with JDK 27, espresso photo resized to each size, medians (`tools/Benchmark.java`):

| Image size | Click, before → after | **Click → wire at 100 px**, before → after | Click → wire at 250 px, after | Worst case: whole image searched, before → after |
|---|---:|---:|---:|---:|
| 0.1 MP | 30 ms → 0.002 ms | 30 ms → **9 ms** | 18 ms | 30 ms → 22 ms |
| 0.25 MP | 84 ms → 0.001 ms | 84 ms → **20 ms** | 33 ms | 91 ms → 58 ms |
| 0.5 MP | 178 ms → 0.001 ms | 177 ms → **44 ms** | 48 ms | 180 ms → 123 ms |
| 1 MP | 374 ms → <0.001 ms | 376 ms → **59 ms** | 118 ms | 380 ms → 263 ms |
| 2 MP | 795 ms → <0.001 ms | 794 ms → **73 ms** | 156 ms | 797 ms → 539 ms |
| 4 MP | 1.73 s → <0.001 ms | 1.74 s → **63 ms** | 426 ms | 1.74 s → 1.14 s |

What changed and why:

- **Lazy search.** Only the region closer to the seed than the cursor (in path cost, not pixels) gets searched. That
  depends on how far you reach, not on how big the photo is, so at 4 MP the first wire is about 28× faster.
- **Search state is kept between moves.** A cursor sweeping outward pays for each new ring of pixels once.
  Moving back over searched ground costs microseconds.
- **Flat primitive arrays and a hand-written binary heap** replace `double[][]`, two `int[][]` parent grids and
  `PriorityQueue<Node>` (one object per queue entry). That makes even the worst case, a cursor at the far corner,
  about 1.5× faster than before.
- **O(1) reset per click.** Arrays are allocated once per image and tagged with a generation number, so a new seed
  doesn't clear millions of entries.
- **Memory is unchanged at about 25 bytes per pixel** (8 B gradient + 8 B distance + 4 B parent + 4 B generation + 1 B settled flag).

### Off the UI thread

The numbers above are search times. They used to be freeze times too, because the search ran on Swing's event
thread: a far jump across a 4 MP photo locked the window for up to about 1.1 s. Now one background thread owns
the search state and the event thread only posts requests and receives paths:

- **Latest cursor wins.** If the mouse moves on while a search runs, that search pauses as soon as the new
  position is queued and keeps its progress, so the next request starts where it left off.
- **Clicks and undo are ordered.** Locking a segment and changing seed go through a FIFO queue. Every result is
  tagged with the seed it belongs to, and the panel drops anything that arrives after that seed was undone.
- **Measured** (`tests/AsyncUndoTest.java`, 4 MP noise image, cursor jumps to the far corner): the mouse handler
  returns in **0.3 ms**; the path arrives about 0.5 s later while the window keeps repainting.

### Interaction extras

| Feature | What it does | Knob |
|---|---|---|
| **Cursor snapping** | The target jumps to the strongest edge pixel within a radius of the cursor, so you don't need to aim precisely | slider, `0`–`10` px (`0` = off) |
| **Boundary freezing** (*Auto-seeding*) | Every 200 ms the live wire is sampled. When a new sample shares ≥ 40 pixels with an earlier one that is > 100 px away, the shared part is promoted to a seed automatically | sidebar switch; `INTERVAL`, `overlapThreshold`, `minDistance` in `ImagePanel` |
| **Edge map** | Shows the Sobel edge strength the wire is following, handy for seeing why it took a route | sidebar switch, or **E** |

## Controls

| Action | Effect |
|---|---|
| Open, drag-and-drop, or a sample on the start screen | Load an image (PNG, JPEG, GIF, BMP); **⌘O / Ctrl+O** |
| Left click | Place the first seed, or lock the current segment |
| Move mouse | Preview the live wire (orange) from the last seed |
| Click the first seed (it grows a ring when you're close enough) | Close the contour; the outside dims and the cut-out appears in the sidebar |
| *Save cut-out*, **⌘S / Ctrl+S** | Save the cut-out as a transparent PNG |
| **⌘Z / Ctrl+Z, Backspace**, right click, or *Undo* | Remove the last seed and its segment; on a closed contour, reopen it |
| **Esc**, or *Reset* | Clear the whole contour |
| **⌘ / Ctrl + scroll**, **⌘+ / ⌘−**, toolbar | Zoom around the cursor; **⌘0** fits the window, **⌘1** is actual size |
| **E** | Toggle the edge map |

The status bar shows the pixel under the cursor, its edge strength, and when the background search is still working.

## Project layout

```text
src/project/
  IntelligentScissors.java   entry point
  MainWindow.java            toolbar, zoomable canvas, sidebar, status bar, open/save, drag-and-drop, shortcuts
  Theme.java                 dark theme: colours, line icons, flat buttons, switches, slider and scroll bars
  ImagePanel.java            interaction, undo, background search thread, rendering, boundary freezing, extraction
  LiveWire.java              lazy Dijkstra over the pixel graph (flat arrays, primitive heap)
  PROJECT_ANALYSIS.md        longer technical write-up
  GradientCalculator.java    Sobel gradient magnitude
tests/
  PathCorrectnessTest.java   live-wire paths vs. a textbook Dijkstra (run by CI)
  AsyncUndoTest.java         background search, responsiveness, undo/reset, random-input fuzz (run by CI)
tools/
  DemoRecorder.java          drives the real ImagePanel headlessly; produces the demo assets and the CI smoke test
  AppScreenshot.java         renders the real window mid-session to docs/assets/app.jpg (needs a display)
  Benchmark.java             timing and memory across image sizes -> CSV (works on old versions too)
  seeds/*.txt                seed points used for each sample photo
  make_gif.py, plot_benchmark.py   GIF assembly and chart (Python + Pillow / matplotlib)
docs/samples/                sample photos (scikit-image data, CC0 / public domain)
docs/assets/                 app.jpg, demo.gif, pipeline.jpg, gallery.jpg, perf-*.png, benchmark*.csv
```

<details>
<summary><b>Tests, demo assets and benchmark</b></summary>

The frames come from the real `ImagePanel`, driven by synthetic mouse events. The recorder clicks each seed in
`tools/seeds/<photo>.txt` and sweeps the cursor roughly toward the next one with a little wobble, the way a hand
moves. Cursor snapping (radius 5) pulls it back onto the edge.

```bash
mkdir -p out
javac -encoding UTF-8 -d out src/project/*.java tools/*.java tests/*.java
java -Djava.awt.headless=true -cp out PathCorrectnessTest docs/samples/chelsea.png
java -Djava.awt.headless=true -cp out AsyncUndoTest
java -Djava.awt.headless=true -cp out DemoRecorder docs/samples/coffee.png tools/seeds/coffee.txt rec
python3 tools/make_gif.py rec/frames docs/assets/demo.gif
java -cp out project.AppScreenshot docs/samples/coffee.png tools/seeds/coffee.txt app.png   # then scale to app.jpg

java -Xmx6g -Djava.awt.headless=true -cp out Benchmark docs/samples/coffee.png docs/assets/benchmark.csv
python3 tools/plot_benchmark.py docs/assets/benchmark-before.csv docs/assets/benchmark.csv docs/assets/perf
```

The recorder stops the boundary-freezing timer so the recording comes out the same every time.
</details>

## Limitations and roadmap

- About 25 bytes of memory per pixel.
- The cut-out is a hard polygon mask, with no feathering or alpha matting.
- A far jump on a large photo no longer freezes the window, but the wire still takes up to about a second to
  catch up (see [Off the UI thread](#off-the-ui-thread)).
- Planned: redo, mask-only export, unit tests for the cost function.

## License

Code: [MIT](LICENSE) © Yihang Hu.
Sample photos in `docs/samples/` come from [scikit-image](https://github.com/scikit-image/scikit-image):
*coffee* (Rachel Michetti, courtesy of Pikolo Espresso Bar, CC0), *chelsea* (Stefan van der Walt, CC0),
*astronaut* (NASA, public domain).
