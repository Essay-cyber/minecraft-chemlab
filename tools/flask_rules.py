"""Compile balanced proton transfers and substitution families into the flask index."""
from math import lcm
from rdkit import Chem
from functools import lru_cache
import json

def extend(cur, put, insert):
    # Keep the exact item keys used by existing worlds across RDKit versions.
    aliases = {}
    for (key,) in cur.execute("select smiles from compounds where instr(smiles,'.')>0 order by smiles"):
        mol = Chem.MolFromSmiles(key)
        if mol: aliases[Chem.MolToSmiles(mol)] = key
    @lru_cache(None)
    def can(s):
        canonical = Chem.MolToSmiles(Chem.MolFromSmiles(s))
        return aliases.get(canonical, canonical)
    names = dict(cur.execute("select smiles,name_zh from compounds"))
    def species(s, name):
        s = can(s)
        if s not in names:
            put(cur, s, name)
            names[s] = name
        return s

    nitrous = species("O=NO","亚硝酸")
    species("C=CC(C)Cl","3-氯-1-丁烯")
    seen = {tuple(sorted(json.loads(r).items())) for r, in cur.execute(
        "select reactants_json from reactions where catalyst is null and min_temp_k<=298 and max_temp_k>=305")}
    def add(title, left, right, low=268, high=390, dry=False):
        key = tuple(sorted((can(s),v) for s,v in left.items()))
        if key in seen: return
        seen.add(key)
        label = " + ".join(names.get(can(s),s).split(" ")[0] for s in left)
        insert(cur,dict(name=title+"："+label,reactants=left,products=right,
            min_temp_k=low,max_temp_k=high,water_sensitive=dry,base_rate=.12,
            yield_ratio=1, releases_gas=bool({"O=C=O","O=S=O","[H][H]"} & right.keys())), "builtin", normalize=can)

    strong = [("Cl","[Cl-]",1,"氯化"),("Br","[Br-]",1,"溴化"),("I","[I-]",1,"碘化"),
              ("O=[N+]([O-])O","O=[N+]([O-])[O-]",1,"硝酸"),
              ("O=S(=O)(O)O","O=S(=O)([O-])[O-]",2,"硫酸")]
    weak = [(nitrous,"O=N[O-]",1,"亚硝酸"),("O=P(O)(O)O","O=P([O-])([O-])[O-]",3,"磷酸"),
            ("Oc1ccccc1","[O-]c1ccccc1",1,"苯酚")]
    acids = Chem.MolFromSmarts("[CX3](=O)[OH]")
    catalog = [(s,Chem.MolFromSmiles(s)) for s in sorted(names) if "." not in s]
    for s,m in catalog:
        if not m: continue
        sites = m.GetSubstructMatches(acids)
        if not sites: continue
        an = Chem.RWMol(m)
        for _,_,o in sites: an.GetAtomWithIdx(o).SetFormalCharge(-1)
        weak.append((s,Chem.MolToSmiles(an),len(sites),names[s].split(" ")[0]))

    metals = [("[Na+]",1,"钠"),("[K+]",1,"钾"),("[Li+]",1,"锂"),("[Ca+2]",2,"钙")]
    for ion,z,metal in metals:
        def salt(anion,n,name):
            q = lcm(z,n)
            return species(".".join([anion]*(q//n)+[ion]*(q//z)), name+metal)
        oh = salt("[OH-]",1,"氢氧化")
        for a,x,n,title in strong+weak:
            q = lcm(z,n)
            ax = salt(x,n,title)
            add("酸碱中和",{a:q//n,oh:q//z},{ax:1,"O":q})
            if (a,x,n,title) in weak:
                for acid,y,k,desc in strong:
                    if a==nitrous and acid not in ("Cl","O=S(=O)(O)O"): continue
                    if a=="O=P(O)(O)O" and k==2: continue
                    t=lcm(q,k)
                    add("强酸酸化",{acid:t//k,ax:t//q},{a:t//n,salt(y,k,desc):t//lcm(k,z)})
            if a==nitrous or title in ("苯酚","磷酸"): continue
            if z==1 and (a,x,n,title) in strong:
                for b,j,gas in [("O=C([O-])[O-]",2,"O=C=O"),("O=C([O-])O",1,"O=C=O"),("O=S([O-])[O-]",2,"O=S=O")]:
                    t=lcm(n,j)
                    add("强酸酸化放气",{a:t//n,salt(b,j,{"O=S=O":"亚硫酸"}.get(gas,"碳酸" if j==2 else "碳酸氢")):t//j},{ax:t//n,gas:t//j,"O":t//j})
            if n==1 and z==1 and (a,x,n,title) in weak:
                add("羧酸中和放气",{a:1,salt("O=C([O-])O",1,"碳酸氢"):1},{ax:1,"O":1,"O=C=O":1})
    for a,x,n,title in strong:
        ammonium = species(x+".[NH4+]"*n,title+"铵")
        add("氨中和",{a:1,"N":n},{ammonium:1})
        for ion,z,metal in metals:
            q=lcm(z,n)
            add("铵盐中和",{ammonium:q//n,ion+".[OH-]"*z:q//z},{"N":q,"O":q,".".join([x]*(q//n)+[ion]*(q//z)):1})

    bases = [("[Li][C](C)(C)C","CC(C)C","[Li+]"),("[Li][CH2]CCC","CCCC","[Li+]"),
             ("[Li][CH](C)CC","CCCC","[Li+]"),("CC(C)[N-]C(C)C.[Li+]","CC(C)NC(C)C","[Li+]"),
             ("[Na+].[H-]","[H][H]","[Na+]"),("[Na+].[NH2-]","N","[Na+]")]
    for s in sorted(names):
        if s.count(".")!=1: continue
        for ion,z,_ in metals[:3]:
            if ion not in s.split("."): continue
            m=Chem.MolFromSmiles(next(p for p in s.split(".") if p!=ion))
            if not m: continue
            hit=m.GetSubstructMatch(Chem.MolFromSmarts("[O-]-[CX4]"))
            if hit:
                m.GetAtomWithIdx(hit[0]).SetFormalCharge(0)
                bases.append((s,Chem.MolToSmiles(m),ion))
    for b,bh,ion in bases:
        for a,x,n,title in strong:
            add("强碱中和",{b:n,a:1},{bh:n,x+("."+ion)*n:1},200,390)
        add("强碱水解淬灭",{b:1,"O":1},{bh:1,ion+".[OH-]":1},180,420)

    ag = "[Ag+].[O-][N+](=O)[O-]"
    pyr = "c1ccncc1"
    phosphines = [(s,m,h[0]) for s,m in catalog if m and
                  (h:=m.GetSubstructMatch(Chem.MolFromSmarts("[PX3+0]([#6])([#6])[#6]")))]
    for s,m in catalog:
        if not m: continue
        label=names[s].split(" ")[0]
        am=m.GetSubstructMatch(Chem.MolFromSmarts("[NH2+0]-c"))
        if am:
            dia=Chem.RWMol(m)
            atom=dia.GetAtomWithIdx(am[0])
            atom.SetFormalCharge(1)
            atom.SetNumExplicitHs(0)
            dia.AddBond(am[0],dia.AddAtom(Chem.Atom("N")),Chem.BondType.TRIPLE)
            product=species(Chem.MolToSmiles(dia)+".[Cl-]",label+"衍生重氮盐（氯化物）")
            add("芳胺重氮化",{s:1,nitrous:1,"Cl":1},{product:1,"O":2},265,293.15)
        hit=m.GetSubstructMatch(Chem.MolFromSmarts("[CX4;!$(C([F,Cl,Br,I])[F,Cl,Br,I]);!$(C-[!#6;!#1;!Cl;!Br;!I])]-[Cl,Br,I]"))
        if not hit: continue
        c,h=hit
        hal=m.GetAtomWithIdx(h).GetSymbol()
        an="["+hal+"-]"
        silver=species("[Ag+]."+an,{"Cl":"氯","Br":"溴","I":"碘"}[hal]+"化银")
        def join(other,i,order,charge):
            g=Chem.RWMol(Chem.CombineMols(m,other))
            j=m.GetNumAtoms()+i
            g.GetAtomWithIdx(j).SetFormalCharge(charge)
            g.AddBond(c,j,order)
            g.RemoveAtom(h)
            Chem.SanitizeMol(g)
            return Chem.MolToSmiles(g)
        alcohol=join(Chem.MolFromSmiles("O"),0,Chem.BondType.SINGLE,0)
        add("硝酸银促水解沉淀",{s:1,ag:1,"O":1},{alcohol:1,silver:1,strong[3][0]:1},273,380)
        if not m.GetAtomWithIdx(c).GetTotalNumHs(): continue
        nitrate=join(Chem.MolFromSmiles("O[N+](=O)[O-]"),0,Chem.BondType.SINGLE,0)
        add("硝酸银亲核取代沉淀",{s:1,ag:1},{nitrate:1,silver:1},273,380,True)
        py=species(join(Chem.MolFromSmiles(pyr),3,Chem.BondType.SINGLE,1)+"."+an,
                   "碘化N-甲基吡啶鎓" if s=="CI" else label+"衍生吡啶鎓盐")
        add("吡啶 N-烷基化",{s:1,pyr:1},{py:1},273,380)
        if m.HasSubstructMatch(acids): continue
        for p,pm,i in phosphines:
            desc=label+"·"+names[p].split(" ")[0]
            ps=species(join(pm,i,Chem.BondType.SINGLE,1)+"."+an,desc+"季鏻盐")
            yl=species(join(pm,i,Chem.BondType.DOUBLE,0),desc+"磷叶立德")
            add("叔膦季鏻盐生成",{s:1,p:1},{ps:1},240,385)
            for b,bh,ion in bases[:5]+[("CC(C)(C)[O-].[K+]","CC(C)(C)O","[K+]")]:
                add("季鏻盐脱质子生成磷叶立德",{ps:1,b:1},{yl:1,bh:1,ion+"."+an:1},180,335,True)
