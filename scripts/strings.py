from pathlib import Path
from xml.sax.saxutils import escape
import json
entries = [s.split('|') for s in Path('spec/strings.txt').read_text().splitlines()]
for i, lang in enumerate(['','-zh-rCN'],1):
    body = '\n'.join(f'    <string name="{row[0]}">{escape(row[i])}</string>' for row in entries)
    Path(f'android/app/src/main/res/values{lang}/strings.xml').write_text('<resources>\n'+body+'\n</resources>\n')
Path('web/src/strings.json').write_text(json.dumps({k:[a,b] for k,a,b in entries},ensure_ascii=False,indent=2))
