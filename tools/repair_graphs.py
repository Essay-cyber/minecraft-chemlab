"""Update only legacy diagrams and known omitted coproducts, keeping all item keys."""
import json, sqlite3, sys
from rdkit import Chem
from build_chem_db import compute_graph_2d

def repair(db):
    for s,graph in db.execute("select smiles,graph_2d from compounds").fetchall():
        if graph and all(len(a)>=5 for a in json.loads(graph)['a']): continue
        m=Chem.MolFromSmiles(s)
        if m is None: raise ValueError(s)
        db.execute("update compounds set graph_2d=? where smiles=?", (compute_graph_2d(m),s))
    key='酸化析晶：苯甲酸钠 + 硫酸制苯甲酸'
    salt='[Na+].[Na+].[O-]S(=O)(=O)[O-]'
    assert db.execute("select 1 from compounds where smiles=?",(salt,)).fetchone()
    db.execute("update reactions set products_json=? where name=? and source='builtin'",
        (json.dumps({'O=C(O)c1ccccc1':2.0,salt:1.0},separators=(',',':')),key))

if __name__=='__main__':
    with sqlite3.connect(sys.argv[1]) as db: repair(db)
