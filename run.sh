#!/usr/bin/env sh
# Build and launch Intelligent Scissors. Requires a JDK (8 or newer) on PATH.
#   ./run.sh              compile into out/ and open the window (drop or open an image)
#   ./run.sh photo.png    compile and open photo.png directly
#   ./run.sh --jar        also package out/IntelligentScissors.jar
set -e
if [ -n "$1" ] && [ "$1" != "--jar" ]; then
  IMAGE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"  # absolute, before we cd
fi
cd "$(dirname "$0")"
rm -rf out && mkdir -p out
javac -encoding UTF-8 -d out src/project/*.java
if [ "$1" = "--jar" ]; then
  jar cfe out/IntelligentScissors.jar project.IntelligentScissors -C out project
  echo "Built out/IntelligentScissors.jar"
  exit 0
fi
exec java -cp out project.IntelligentScissors ${IMAGE:+"$IMAGE"}
