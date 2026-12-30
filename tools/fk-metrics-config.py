import json,os,sys,re,pathlib
p=pathlib.Path(sys.argv[1]);q=json.loads((pathlib.Path(__file__).resolve().parent/'fk-metrics-public-options.json').read_text())
assert set(q)=={'enabled','namespace','slug','packageName','projectId','databaseUrl','applicationId','apiKey'}
assert q['enabled'] is True and q['namespace']=='test' and q['slug']==sys.argv[2] and q['packageName']==sys.argv[3]
assert q['projectId']=='fk-play-panel-metrics' and q['databaseUrl']=='https://fk-play-panel-metrics-default-rtdb.europe-west1.firebasedatabase.app'
assert re.fullmatch(r'1:[0-9]+:android:[a-f0-9]+',q['applicationId']) and re.fullmatch(r'AIza[A-Za-z0-9_-]{35}',q['apiKey'])
p.parent.mkdir(parents=True,exist_ok=True)
with p.open('x') as f:json.dump(q,f,separators=(',',':'))
p.chmod(0o600)
print('PASS scoped QA client configuration validated (contents suppressed)')
