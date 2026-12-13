#!/usr/bin/env python3
"""Collect raw memory samples on an explicitly ADB-authorized Android device."""
import argparse, datetime, json, pathlib, re, subprocess, time
parser=argparse.ArgumentParser()
parser.add_argument('--package',action='append',required=True)
parser.add_argument('--scenario',required=True)
parser.add_argument('--output',type=pathlib.Path,required=True)
parser.add_argument('--serial')
args=parser.parse_args()
adb=['adb']+(['-s',args.serial] if args.serial else [])
def shell(*cmd):return subprocess.check_output(adb+['shell',*cmd],text=True,timeout=30)
for package in args.package:
 if not re.fullmatch(r'[A-Za-z0-9_.]+',package):raise ValueError('Invalid package')
metadata={'scenario':args.scenario,'packages':args.package,'fingerprint':shell('getprop','ro.build.fingerprint').strip(),'abi':shell('getprop','ro.product.cpu.abi').strip(),'samples':[]}
for sample in range(3):
 uids=set()
 for package in args.package:
  listing=shell('cmd','package','list','packages','-U',package)
  for line in listing.splitlines():
   match=re.fullmatch(r'package:'+re.escape(package)+r' uid:(\d+)',line.strip())
   if match:uids.add(match.group(1))
 processes=[]
 # Numeric UID filtering also captures the engine, tools and MCP processes of each package.
 listing=shell('ps','-A','-n','-o','UID,PID,PPID,RSS,NAME')
 for line in listing.splitlines()[1:]:
  columns=line.split(None,4)
  if len(columns)!=5 or columns[0] not in uids:continue
  uid,pid,parent,rss,name=columns
  processes.append({'uid':int(uid),'pid':int(pid),'ppid':int(parent),'rss_KiB':int(rss),'name':name,'dumpsys_meminfo':shell('dumpsys','meminfo',pid)})
 metadata['samples'].append({'at':datetime.datetime.now(datetime.timezone.utc).isoformat(),'processes':processes})
 if sample<2:time.sleep(10)
args.output.parent.mkdir(parents=True,exist_ok=True)
args.output.write_text(json.dumps(metadata,indent=2))
print(args.output)
