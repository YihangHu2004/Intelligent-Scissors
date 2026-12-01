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
  <img src="docs/assets/demo.gif" width="520" alt="Live-wire tracing an apple: the contour snaps to the edge as the cursor moves, six clicks close it, and the cut-out appears on a transparent background">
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
  <img src="docs/assets/pipeline.png" alt="Left: Sobel gradient map, where edges are bright. Middle: the traced contour with yellow seed points. Right: the extracted object on a transparent background.">
</p>
<p align="center"><sub>Sobel edge strength → shortest path between seeds → polygon fill to a transparent PNG</sub></p>

1. **Edge map.** A 3×3 Sobel filter gives each pixel an edge strength $G = \sqrt{G_x^2 + G_y^2}$ (left).
2. **Cost graph.** Every pixel is a node connected to its 8 neighbours. Stepping between two pixels costs
   $\frac{1}{1 + \frac{G(p)+G(q)}{2}}$, times $\sqrt{2}$ for a diagonal step, so crossing a strong edge is cheap.
3. **Live wire.** Dijkstra runs once from each new seed and stores a parent pointer for every pixel.
   Each mouse move then only walks those pointers back from the cursor, which is fast enough to redraw on every move (middle).
4. **Cut-out.** The locked segments form a closed polygon. Pixels inside it are copied into an ARGB image
   and everything else is transparent (right).

The middle panel also shows how the algorithm behaves: between the two top seeds the wire runs up and around the
stem, because that is the strongest edge on the way. That is why the stem ends up in the cut-out.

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
  DemoRecorder.java          drives the real ImagePanel headlessly; produces the README assets and the CI smoke test
  make_scene.py, make_gif.py synthetic demo image and GIF assembly (Python + Pillow)
docs/assets/                 demo.gif, pipeline.png, demo-input.png
```

<details>
<summary><b>Regenerating the demo assets</b></summary>

The demo image is synthetic (drawn by `tools/make_scene.py`), so it carries no licensing questions.
The frames come from the real `ImagePanel`, driven by synthetic mouse events:

```bash
mkdir -p out
javac -encoding UTF-8 -d out src/project/*.java tools/DemoRecorder.java
java -Djava.awt.headless=true -cp out DemoRecorder docs/assets/demo-input.png tools/demo-outline.txt rec
python3 tools/make_gif.py rec/frames docs/assets/demo.gif
```

The recorder stops the boundary-freezing timer so the recording comes out the same every time. Expect one harmless
`HeadlessException` from the cut-out preview window.
</details>

## Limitations and roadmap

- Each seed runs Dijkstra over the whole image on the UI thread, so clicks lag on large photos.
  Next steps: a background worker and a search bounded around the cursor.
- The distance and parent grids use memory proportional to image size.
- No undo yet: a stray click means starting over.
- The cut-out is a hard polygon mask, with no feathering or alpha matting.
- Planned: undo/reset, mask-only export, unit tests for the cost function and path reconstruction.

## License

[MIT](LICENSE) © Yihang Hu
