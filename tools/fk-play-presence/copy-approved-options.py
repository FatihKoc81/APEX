import json,re,pathlib,sys
slug,pkg,out=sys.argv[1:]
p=pathlib.Path(out);cfg=pathlib.Path('tools/fk-play-presence/public-options.json')
j=json.loads(cfg.read_text())
assert set(j)=={'enabled','namespace','slug','packageName','projectId','databaseUrl','applicationId','apiKey'}
assert j['enabled'] is True and j['namespace']=='play' and j['slug']==slug and j['packageName']==pkg
assert j['projectId']=='fk-play-production-metrics'
assert j['databaseUrl']=='https://fk-play-production-metrics-default-rtdb.europe-west1.firebasedatabase.app'
assert re.fullmatch(r'1:[0-9]+:android:[a-f0-9]+',j['applicationId']) and re.fullmatch(r'AIza[A-Za-z0-9_-]{35}',j['apiKey'])
p.parent.mkdir(parents=True,exist_ok=True);assert not p.exists()
p.write_text(json.dumps(j,separators=(',',':')))
print('PASS scoped public-by-design production SDK client options only; no owner private data or admin credentials')
