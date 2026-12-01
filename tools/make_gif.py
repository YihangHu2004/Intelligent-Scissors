import sys, glob, os
from PIL import Image
src, dst = sys.argv[1], sys.argv[2]
files = sorted(glob.glob(os.path.join(src, "f*.png")))
frames = [Image.open(f).convert("RGB") for f in files]
pal = frames[len(frames)//2].quantize(colors=255, method=Image.Quantize.MEDIANCUT)
q = [f.quantize(palette=pal, dither=Image.Dither.NONE) for f in frames]
q[0].save(dst, save_all=True, append_images=q[1:], duration=60, loop=0, optimize=True)
print(len(q), os.path.getsize(dst)//1024, "KB")
