import sys, shutil, sqlite3
from build_chem_db import upsert_compound_from_smiles, insert_reaction
from flask_rules import extend
from repair_graphs import repair
if __name__ == '__main__':
    shutil.copyfile(sys.argv[1],sys.argv[2])
    with sqlite3.connect(sys.argv[2]) as db:
        extend(db.cursor(),upsert_compound_from_smiles,insert_reaction)
        repair(db)
        db.execute('ANALYZE')

