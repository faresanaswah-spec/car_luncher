import os
from PIL import Image, ImageDraw
sizes = {'mdpi':48,'hdpi':72,'xhdpi':96,'xxhdpi':144,'xxxhdpi':192}
for name, s in sizes.items():
    d = f'app/src/main/res/mipmap-{name}'
    os.makedirs(d, exist_ok=True)
    img = Image.new('RGBA', (s, s), (11, 13, 16, 255))
    dr = ImageDraw.Draw(img)
    dr.rounded_rectangle([s*0.18, s*0.30, s*0.82, s*0.70], radius=s*0.12, fill=(62,106,225,255))
    dr.rounded_rectangle([s*0.30, s*0.20, s*0.70, s*0.38], radius=s*0.08, fill=(244,246,248,255))
    img.save(f'{d}/ic_launcher.png')
os.makedirs('app/src/main/res/drawable-nodpi', exist_ok=True)
img = Image.new('RGBA', (432, 432), (0,0,0,0))
dr = ImageDraw.Draw(img)
dr.rounded_rectangle([78,130,354,302], radius=52, fill=(62,106,225,255))
dr.rounded_rectangle([130,86,302,164], radius=36, fill=(244,246,248,255))
img.save('app/src/main/res/drawable-nodpi/ic_launcher_foreground.png')
print('icons ok')
