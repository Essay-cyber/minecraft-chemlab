"""Compare the pristine 0.1.2 and 0.1.3 built-in libraries."""
import csv,json,sqlite3,sys
from pathlib import Path

def read(path):
    db=sqlite3.connect(Path(path).resolve().as_uri()+"?mode=ro",uri=True)
    db.row_factory=sqlite3.Row
    return db

before,after=map(read,sys.argv[1:3])
old={r["id"]:r for r in before.execute("select * from reactions where source='builtin'")}
names=dict(after.execute("select smiles,name_zh from compounds"))
patch=dict(after.execute("select old_name,new_name from balance_patch"))
def describe(raw):
    return " + ".join(f"{amount:g} × {names[key]}" for key,amount in json.loads(raw).items())

with open(sys.argv[3],"w",encoding="utf-8-sig",newline="") as fp:
    out=csv.writer(fp)
    out.writerow(["内置库编号","变更","原名称","新版名称","原反应物","原产物","新版反应物","新版产物","需无水","催化条件键","新版反应物 SMILES 与系数","新版产物 SMILES 与系数"])
    edits=added=0
    for r in after.execute("select * from reactions where source='builtin' order by id"):
        prev=old.get(r['id'])
        if prev:
            if prev["name"] not in patch: continue
            assert patch[prev["name"]]==r["name"]
            edits+=1
        else:added+=1
        out.writerow([r["id"],"修订" if prev else "新增",prev["name"] if prev else "",r["name"],
            describe(prev["reactants_json"]) if prev else "",describe(prev["products_json"]) if prev else "",
            describe(r["reactants_json"]),describe(r["products_json"]),
            "是" if r["water_sensitive"] else "否",r["catalyst"] or "",r["reactants_json"],r["products_json"]])
assert edits==160 and added==42
print(edits,added)
