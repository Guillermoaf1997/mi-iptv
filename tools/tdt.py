# Genera tdt.m3u8 a partir de TELEVISION.md de TDTChannels (LaQuay/TDTChannels, Apache 2.0)
import re, sys, urllib.request
src = sys.argv[1] if len(sys.argv) > 1 else None
md = open(src, encoding='utf-8').read() if src else urllib.request.urlopen(
  'https://raw.githubusercontent.com/LaQuay/TDTChannels/master/TELEVISION.md', timeout=30).read().decode()
out, sec, sub = ['#EXTM3U'], '', ''
for l in md.splitlines():
  if l.startswith('## '): sec, sub = l[3:].strip(), ''
  elif l.startswith('### '): sub = l[4:].strip()
  elif l.startswith('|') and 'm3u8' in l:
    c = [x.strip() for x in l.strip('|').split('|')]
    m = re.search(r'\[m3u8[^\]]*\]\((https?://[^)\s]+)\)', c[1] if len(c) > 1 else '')
    if not m: continue
    logo = re.search(r'\[logo\]\(([^)]+)\)', l)
    g = (sec + ' · ' + sub) if sub else sec
    out.append(f'#EXTINF:-1 tvg-logo="{logo.group(1) if logo else ""}" group-title="{g}",{c[0]}')
    out.append(m.group(1))
open('tdt.m3u8', 'w', encoding='utf-8').write('\n'.join(out) + '\n')
print((len(out) - 1) // 2, 'canales')
