"""List mass/charge discrepancies without silently inferring missing byproducts."""
import csv, json, sqlite3, sys
from collections import Counter
from rdkit import Chem, RDLogger
RDLogger.DisableLog("rdApp.warning")
db=sqlite3.connect(sys.argv[1])
inventory={}
graphs=0
for s,g in db.execute("select smiles,graph_2d from compounds"):
    m=Chem.MolFromSmiles(s)
    if m is None: raise ValueError(s)
    inventory[s]=Counter(a.GetSymbol() for a in Chem.AddHs(m).GetAtoms())
    inventory[s]["charge"]=Chem.GetFormalCharge(m)
    atoms=json.loads(g)["a"]
    assert all(len(a)>=5 for a in atoms),s
    assert sum(a[3] for a in atoms)==Chem.GetFormalCharge(m),s
    graphs+=1
def total(side):
    result=Counter()
    for s,v in side.items():
        for a,n in inventory[s].items(): result[a]+=v*n
    return result
failures=0
with open(sys.argv[2],"w",encoding="utf-8-sig",newline="") as f:
    writer=csv.writer(f)
    writer.writerow(["反应编号","反应名","反应物合计减产物合计（正值为产物侧缺少）","反应物 SMILES 和系数","产物 SMILES 和系数"])
    for i,n,r,p in db.execute("select id,name,reactants_json,products_json from reactions order by id"):
        left,right=json.loads(r),json.loads(p)
        index={s for s, in db.execute("select reactant_smiles from reaction_reactants where reaction_id=?",(i,))}
        assert index==set(left), (i,index,left)
        delta=total(left)
        delta.subtract(total(right))
        errors={k:v for k,v in delta.items() if abs(v)>1e-6}
        if errors:
            writer.writerow([i,n,"  ".join(f"{a} {v:+g}" for a,v in sorted(errors.items())),r,p])
            failures+=1
print("graphs",graphs,"unbalanced",failures)
