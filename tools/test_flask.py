import sqlite3,json,sys
from collections import Counter
from functools import lru_cache
from rdkit import Chem, RDLogger
RDLogger.DisableLog('rdApp.warning')
db=sqlite3.connect(sys.argv[1])
assert db.execute('pragma integrity_check').fetchone()==('ok',)
@lru_cache(None)
def atoms(s):
    m=Chem.MolFromSmiles(s)
    assert m,s
    a=Counter(i.GetSymbol() for i in Chem.AddHs(m).GetAtoms())
    a['charge']=Chem.GetFormalCharge(m)
    return a
def total(side):
    out=Counter()
    for s,v in side.items():
        assert db.execute('select 1 from compounds where smiles=?',(s,)).fetchone(),s
        for e,n in atoms(s).items():out[e]+=n*v
    return out
cnt=Counter()
for i,name,l,r in db.execute('select id,name,reactants_json,products_json from reactions where id>?',(int(sys.argv[2]),)):
    l,r=json.loads(l),json.loads(r)
    assert total(l)==total(r),(name,l,r,total(l),total(r))
    assert set(l)=={x for x, in db.execute('select reactant_smiles from reaction_reactants where reaction_id=?',(i,))}
    cnt[name.split('：')[0]]+=1
print(cnt,sum(cnt.values()))
def match(t,*inputs):
    q="""select name,products_json from reactions r join reaction_reactants rr on r.id=rr.reaction_id
    where rr.reactant_smiles in (%s) and min_temp_k<=? and max_temp_k>=? and (?=0 or water_sensitive=0)
    and catalyst is null group by r.id having count(*)=reactant_count order by reactant_count desc,r.id asc"""%','.join('?'*len(inputs))
    rows=db.execute(q,inputs+(t,t,int('O' in inputs))).fetchall()
    assert rows, inputs
    print(rows[0])
    return json.loads(rows[0][1])
assert db.execute("select name_zh from compounds where smiles='O=NO'").fetchone()==("亚硝酸",)
assert "O=NO" in match(288.65,"Cl","O=N[O-].[Na+]")
assert "N#[N+]c1ccccc1.[Cl-]" in match(288.65,"O=NO","Nc1ccccc1","Cl","O","[Cl-].[Na+]")
for s in ("C=CC(C)Cl","CCOC(=O)CBr"):
    base="[Li][C](C)(C)C"
    salt=next(iter(match(303.75,s,"CCP(CC)CC",base,"CCCCC")))
    assert "[P+]" in salt
    assert any("=P" in y or "P(=" in y or "P=" in y for y in match(303.75,salt,base))
assert "C[n+]1ccccc1.[I-]" in match(297.95,"CCOCC","CI","c1ccncc1")
for extra in [(),("O",)]:
    assert "[Ag+].[Br-]" in match(298,"CCBr","[Ag+].[O-][N+](=O)[O-]",*extra)
assert "CC(C)O" in match(298,"CC(C)[O-].[Li+]","O")
assert "CC(=O)O" in match(298,"Cl","CC(=O)[O-].[Na+]")
assert "O" in match(298,"O=S(=O)(O)O","[K+].[OH-]")
