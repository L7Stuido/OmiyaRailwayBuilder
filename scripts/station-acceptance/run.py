import os,shutil,subprocess,pathlib,json,re,sys,zipfile,hashlib
from pathlib import Path
import nbtlib as n
sources=Path(__file__).resolve().parent
project=sources.parent.parent
version=sys.argv[1] if len(sys.argv)>1 else '47'
qa='NetworkAcceptance' if int(version)>=39 else 'StationAcceptance'
here=project/('build/alpha'+version+'-qa')
here.mkdir(parents=True,exist_ok=True)
shutil.copyfile(sources/(qa+'.java'),here/(qa+'.java'))
game=Path(os.environ.get('MINECRAFT_ROOT','C:/Minecraft/.minecraft'))
instance=os.environ.get('MINECRAFT_INSTANCE','1.21.1SS43')
src=game/'versions'/instance

run=Path(os.environ['TEMP'])/('omiya-station-qa-'+instance+'-'+version)
run.mkdir(exist_ok=True)
mods=run/'mods'; mods.mkdir(exist_ok=True)
active=sorted((src/'mods').glob('*.jar'))
loft=[p for p in active if p.name.startswith('axiom-connected-loft-')]
assert len(loft)<=1
def digest(path):
 with path.open('rb') as file:return hashlib.file_digest(file,'sha256').hexdigest()
for f in active:
 if f not in loft:shutil.copy2(f,mods/f.name)
jar=next((project/'build/libs').glob('*alpha.'+version+'.jar'));shutil.copy2(jar,mods/jar.name)
expected={p.name for p in active if p not in loft}|{jar.name}
old=run/'prior-mods';old.mkdir(exist_ok=True)
for candidate in mods.glob('*.jar'):
 if candidate.name not in expected and candidate.name!='acl36-acceptance.jar':
  candidate.replace(old/candidate.name)
assert {p.name for p in mods.glob('*.jar') if p.name!='acl36-acceptance.jar'}==expected
manifest={p.name:digest(p) for p in [p for p in active if p not in loft]+[jar]}
assert all(digest(mods/name)==sha for name,sha in manifest.items())
(here/'full-client-mods.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf8')
print('Verified',len(manifest),'active mod jars, including the release candidate.',flush=True)
if not (run/'config').exists():
 for folder in ['config','defaultconfigs','resourcepacks','shaderpacks','omiyadoors','railxomiyaplus','shanhaii_omiya_dashpanels','no_horizon_custom_wheels','moonlight-global-datapacks','skin_palettes','armourers_workshop','signpic']:
  if (src/folder).is_dir():shutil.copytree(src/folder,run/folder,dirs_exist_ok=True)
fml=run/'config/fml.toml'
if fml.exists():fml.write_text(re.sub(r'(?m)^maxThreads = -?\d+', 'maxThreads = 1',fml.read_text('utf8')), 'utf8')
config=run/'config/axiom-connected-loft';config.mkdir(parents=True,exist_ok=True)

for f in ['rail-templates.nbt','rail-alignment.nbt']:
 original=src/'config/axiom-connected-loft'/f
 if original.is_file():shutil.copy2(original,config/f)
# Isolated, reproducible station fixtures. Coordinates below are template-local.
def template(name,width,pieces):
 seeds=[]
 for x,y,block in pieces:
  seeds.append(n.Compound({'X':n.Int(x),'Y':n.Int(y),'Z':n.Int(0),'State':n.Compound({'Name':n.String(block)})}))
 return n.Compound({'Name':n.String(name),'Width':n.Int(width),'Depth':n.Int(1),'Seeds':n.List[n.Compound](seeds)})
tpl=n.File() if qa=='NetworkAcceptance' else n.load(config/'rail-templates.nbt')
if qa=='NetworkAcceptance':
 # Start with the reported mixed template in Base and no independent overhead slot.
 tpl['Base']=n.parse_nbt((sources/'overhead-reference.snbt').read_text('utf8'))
else:
 tpl['Base']=template('单股碎石路基',7,[(x,0,'minecraft:andesite') for x in range(7)]+[(3,1,'create:track')])
 tpl['Pole']=template('可伸缩横梁',7,[(0,y,'minecraft:polished_andesite') for y in range(6)]+[(x,6,'minecraft:iron_block') for x in range(7)]+[(4,5,'electroenergetics:catenary_holder')])
 if os.environ.get('ACL38_PW','1')=='1':
  for seed in tpl['Pole']['Seeds']:
   state=seed['State'];x=int(seed['X']);y=int(seed['Y'])
   if y==6 and x>0:
    state['Name']=n.String('pantographsandwires:power_line_bracket_galvanized')
    state['Properties']=n.Compound({k:n.String(v) for k,v in dict(connection_type='at_post' if x==1 else 'none',post_type='wall',half='top',facing='east',rotation='1',multipart_segment='1').items()})
   elif x==0:
    state['Name']=n.String('pantographsandwires:h_beam_mast_galvanized')
    state['Properties']=n.Compound({'facing':n.String('east'),'rotation':n.String('1')})
tpl.save(config/'rail-templates.nbt',gzipped=True)
# Reuse a specific saved 20x5 single-track base for the offset-node regression.
# Only its Base slot is copied into the isolated world.
custom=os.environ.get('RAIL_QA_OFFSET_BASE') if int(version)>=42 else None
if custom:
 fixture=n.load(custom)
 n.File({key:fixture[key] for key in ('Base','Pole') if key in fixture}).save(run/'offset-base.nbt',gzipped=True)
if int(version)>=40:shutil.copyfile(sources/'asymmetric-track.snbt',run/'asymmetric-track.snbt')
world_name='AcceptanceFull'+str(len(list((run/'saves').glob('AcceptanceFull*'))))
if os.environ.get('ACL_RESUME'): world_name=os.environ['ACL_RESUME']
world=run/'saves'/world_name;world.mkdir(parents=True,exist_ok=True)
if not (world/'level.dat').exists():
 level=n.load(Path(os.environ['RAIL_QA_LEVEL']))
 data=level['Data'];data['SpawnX']=n.Int(0);data['SpawnY']=n.Int(0);data['SpawnZ']=n.Int(0)
 data['LevelName']=n.String('Rail acceptance');data['allowCommands']=n.Byte(1);data['GameType']=n.Int(1)
 data.pop('Player',None);data['GameRules']['doMobSpawning']=n.String('false')
 level.save(world/'level.dat')
if not (run/'options.txt').exists():
 options=(src/'options.txt').read_text(encoding='utf8').splitlines()
 profile=dict(lang='zh_cn',renderDistance='6',simulationDistance='5',guiScale='2',pauseOnLostFocus='false',onboardAccessibility='false',skipMultiplayerWarning='true',soundCategory_master='0.0')
 (run/'options.txt').write_text('\n'.join([line for line in options if line.partition(':')[0] not in profile]+[k+':'+v for k,v in profile.items()])+'\n',encoding='utf8')
natives=run/'natives';natives.mkdir(exist_ok=True)
for f in (src/(instance+'-natives')).glob('*.dll'):
 if not (natives/f.name).exists():shutil.copy2(f,natives/f.name)
v=json.loads((src/(instance+'.json')).read_text(encoding='utf-8-sig'))
def allowed(rule):
 return rule.get('os',{}).get('name','windows')=='windows' and rule.get('os',{}).get('arch','x86_64')!='x86' and not rule.get('features')
def enabled(entry):
 return 'rules' not in entry or next((r['action']=='allow' for r in reversed(entry['rules']) if allowed(r)),False)
cp=[str(game/'libraries'/i['downloads']['artifact']['path']) for i in v['libraries'] if enabled(i) and 'artifact' in i['downloads']]
cp=list(dict.fromkeys(p for p in cp if Path(p).exists()))
cp.append(str(src/(instance+'.jar')))
vals=dict(library_directory=(game/'libraries').as_posix(),classpath_separator=';',classpath=';'.join(cp),natives_directory=natives.as_posix(),launcher_name='RailAcceptance',launcher_version='1',version_name=instance,auth_player_name='RailAcceptance',game_directory=run.as_posix(),assets_root=(game/'assets').as_posix(),assets_index_name=v['assetIndex']['id'],auth_uuid='23fc02d3114147c48ab7666d5d02cfb7',auth_access_token='0',clientid='0',auth_xuid='0',user_type='legacy',version_type='release')
def args(values):
 out=[]
 for a in values:
  if not isinstance(a,str):
   if not enabled(a):continue
   a=a['value']
  for el in ([a] if isinstance(a,str) else a):out.append(re.sub(r'\$\{(\w+)\}',lambda m:vals[m[1]],el))
 return out
j=Path(os.environ.get('JAVA_HOME','C:/JDK21'))/'bin'
if (here/(qa+'.java')).exists():
 compile_path=Path(os.environ['RAIL_COMPILE_PATH'])
 files=compile_path.read_text('utf8').splitlines()
 sources=here/('classes-'+qa);sources.mkdir(exist_ok=True)
 # Current working directory resolves project paths without encoding them in javac's arg file.
 cpfile=here/(qa+'.args')
 cpfile.write_text('-proc:none\n-encoding\nUTF-8\n-classpath\n"'+(';'.join(['build/classes/java/main']+files)).replace('\\','/')+'"\n-d\nbuild/alpha'+version+'-qa/classes-'+qa+'\nbuild/alpha'+version+'-qa/'+qa+'.java',encoding='utf8')
 subprocess.run([str(j/'javac.exe'),'-J-Dfile.encoding=UTF-8','@build/alpha'+version+'-qa/'+qa+'.args'],cwd=project,check=True)
 with zipfile.ZipFile(mods/'acl36-acceptance.jar','w') as z:
  z.writestr('META-INF/neoforge.mods.toml','modLoader="javafml"\nloaderVersion="[4,)"\nlicense="Test"\n[[mods]]\nmodId="acl36_acceptance"\nversion="1"\ndisplayName="Rail acceptance"\n')
  for f in (sources/'verification').rglob('*.class'):z.write(f,f.relative_to(sources).as_posix())
command=['-Dacl.qa.offsetBase='+str(bool(custom)).lower(),'-Dacl.qa.version='+version,'-Xmx8G','-XX:ActiveProcessorCount=6']+args(v['arguments']['jvm'])+[v['mainClass']]+args(v['arguments']['game'])+['--quickPlaySingleplayer',world_name,'--width','1440','--height','960']
(run/'launch.args').write_text('\n'.join('"'+s.replace('\\','/')+'"' for s in command),encoding='utf8')
logfile=here/('full-client-'+qa+('-station' if os.environ.get('RAIL_QA_STATION_ONLY') else '')+('-3d' if os.environ.get('ACL_PURE_3D') else '')+'-'+version+'.log')
with logfile.open('wb') as log:
 proc=subprocess.Popen([str(j/'javaw.exe'),'@launch.args'],cwd=run,stdout=log,stderr=subprocess.STDOUT)
 print('Independent Minecraft client PID',proc.pid,'at',run,flush=True)
 # Some mods keep the JVM alive after Minecraft.stop(). End the isolated test after its verdict.
 import time
 for i in range(360):
  if proc.poll() is not None:break
  time.sleep(2)
  tail=logfile.read_bytes()[-3000000:]
  if any(marker in tail for marker in (b'ACL38 FAIL',b'ACL38 PASS COMPLETE',b'ACL38 COMPLETE MODPACK BOOT')):
   time.sleep(5)
   if proc.poll() is None:proc.terminate()
   break
 if proc.poll() is None:proc.terminate()
 proc.wait()
 print('Client exit',proc.returncode)
if b'ACL38 PASS COMPLETE' not in logfile.read_bytes():sys.exit('Station acceptance did not complete')
