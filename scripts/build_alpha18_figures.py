from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'docs/rail-guide-assets'
def font(n,b=False):return ImageFont.truetype('C:/Windows/Fonts/msyhbd.ttc' if b else 'C:/Windows/Fonts/msyh.ttc',n)
def page(title,sub):
    im=Image.new('RGB',(1360,800),'#f3f7fb');d=ImageDraw.Draw(im)
    d.text((40,25),title,font=font(32,True),fill='#14344b')
    d.text((40,80),sub,font=font(20),fill='#536d80')
    return im,d
im,d=page('合并挖填方模板：轨道基准与左右镜像','原理示意 · 材料颜色仅用于说明；半侧用途由本地 X 坐标确定')
for box in [(40,135,655,745),(685,135,1320,745)]:d.rounded_rectangle(box,18,fill='white',outline='#dae4ed',width=2)
d.text((65,155),'保存一份模板',font=font(26,True),fill='#14344b')
d.line((340,220,340,590),fill='#7b93a3',width=2)
d.line((80,400,625,400),fill='#16856b',width=3)
d.polygon([(100,230),(220,230),(290,385),(100,385)],fill='#ef9e56',outline='#ba6633')
d.polygon([(350,420),(430,420),(555,590),(350,590)],fill='#70b6db',outline='#267ba4')
d.rectangle((285,390,420,420),fill='#a8aeb4')
for x in [310,380]:d.line((x,379,x,390),fill='#1a7969',width=7)
d.text((80,200),'西 / X−：挖方',font=font(22,True),fill='#b26026')
d.text((395,605),'东 / X+：填方',font=font(22,True),fill='#1d749e')
d.text((350,270),'轨道中心',font=font(20),fill='#16856b')
d.text((65,650),'保留轨道标记，自动对齐普通路基轨高。',font=font(20),fill='#536d80')
d.text((65,685),'填方保存实体；挖方逐层保存护坡轮廓。',font=font(20),fill='#536d80')
d.text((710,155),'施工时按两侧地面高度分别选择',font=font(25,True),fill='#14344b')
for y,mirror in [(300,False),(520,True)]:
    d.rectangle((935,y-12,1070,y+12),fill='#a8aeb4')
    if not mirror:
        d.polygon([(735,y-90),(830,y-90),(920,y),(735,y)],fill='#ef9e56')
        d.polygon([(1070,y),(1125,y+70),(1070,y+70)],fill='#70b6db')
        d.line((715,y-80,815,y-80,905,y-20),fill='#735c47',width=5)
        d.line((1090,y+70,1290,y+70),fill='#735c47',width=5)
        text='左侧挖方；右侧填方'
    else:
        d.polygon([(935,y),(880,y+70),(935,y+70)],fill='#70b6db')
        d.polygon([(1090,y),(1180,y-90),(1280,y-90),(1280,y)],fill='#ef9e56')
        d.line((715,y+70,915,y+70),fill='#735c47',width=5)
        d.line((1100,y-20,1190,y-80,1290,y-80),fill='#735c47',width=5)
        text='左右地形反转 → 两个剖面镜像使用'
    d.text((730,y+110),text,font=font(21,True),fill='#14344b')
d.text((710,695),'按地表裁切；模板高度不足时反馈里程。',font=font(20),fill='#536d80')
im.save(OUT/'civil-earthworks.png')

im,d=page('桥柱落地、洞门方向与可分享预设','原理示意 · 右侧参数窗口可拖动；预览与施工使用同一份服务端地形高度')
d.rounded_rectangle((40,135,810,745),18,fill='white',outline='#dae4ed',width=2)
d.rectangle((80,235,760,260),fill='#9dabb6')
d.text((80,175),'沿桥段按间隔布置',font=font(26,True),fill='#14344b')
for x,ground in [(200,500),(430,560),(660,465)]:
    d.rectangle((x-25,260,x+25,330),fill='#8d98a2')
    d.rectangle((x-25,330,x+25,ground+35),fill='#62b2d5')
    d.line((x-55,ground,x+55,ground),fill='#705941',width=5)
    d.line((x+40,ground,x+40,ground+35),fill='#d88636',width=4)
d.line((80,500,200,500,430,560,660,465,760,465),fill='#705941',width=4)
d.text((90,600),'蓝色：复制最低结构层向下延伸',font=font(22),fill='#267ba4')
d.text((90,640),'橙色：插入地表深度；斜地逐列落地',font=font(22),fill='#a96723')
d.text((90,685),'超过高度范围的整组柱位跳过，并显示计数。',font=font(20),fill='#536d80')
d.rounded_rectangle((845,135,1320,745),18,fill='white',outline='#dae4ed',width=2)
d.text((870,160),'地形适配与模板预设',font=font(26,True),fill='#14344b')
for i,(label,value) in enumerate([('桥柱间隔','1～256m'),('最小 / 最大高度','0～384 / 1～384格'),('插入地表','0～64格')]):
    y=220+i*65;d.text((875,y),label,font=font(20),fill='#536d80');d.text((875,y+27),value,font=font(21,True),fill='#14344b')
d.line((875,430,1290,430),fill='#dae4ed',width=2)
d.text((875,455),'洞门 +Z 朝洞内',font=font(22,True),fill='#14344b')
d.text((875,495),'入口正向 → 洞身 ← 出口反向',font=font(21),fill='#536d80')
d.line((875,545,1290,545),fill='#dae4ed',width=2)
d.text((875,570),'7 个模板槽 + 参数 → .snbt',font=font(22,True),fill='#14344b')
d.text((875,615),'保存 / 读取 / 替换单槽 / 文本编辑',font=font(20),fill='#536d80')
d.text((875,665),'config/axiom-connected-loft/',font=font(19),fill='#267ba4')
d.text((875,695),'presets/线路名称.snbt',font=font(19),fill='#267ba4')
im.save(OUT/'civil-piers-presets.png')
print('Wrote two civil construction diagrams')
