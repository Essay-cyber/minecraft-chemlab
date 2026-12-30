"""Apply reviewed stoichiometric changes to the pristine ChemLab 0.1.2 catalog."""
from pathlib import Path
import json, sqlite3, shutil, sys
from rdkit import Chem, RDLogger
from build_chem_db import upsert_compound_from_smiles
RDLogger.DisableLog("rdApp.warning")
def dump(d):
    return json.dumps({k:float(v) for k,v in d.items()},separators=(',',':'))

def balance(db):
    cur=db.cursor()
    assert cur.execute("select count(*) from reactions").fetchone()[0]==3510
    db.execute("create table balance_patch (old_name text primary key, new_name text unique not null)")
    names=dict(db.execute('select smiles,name_zh from compounds'))
    def compound(s,n):
        if s in names:return s
        m=Chem.MolFromSmiles(s)
        if not m:raise ValueError(s)
        key=Chem.MolToSmiles(m)
        if key not in names:
            upsert_compound_from_smiles(cur,key,n)
            names[key]=n
        return key
    def index(i,left):
        db.execute('delete from reaction_reactants where reaction_id=?',(i,))
        db.executemany('insert into reaction_reactants values(?,?)',[(k,i) for k in left])
    def get(i):
        a,b=db.execute('select reactants_json,products_json from reactions where id=?',(i,)).fetchone()
        return json.loads(a),json.loads(b)
    def change(i,*,left=None,right=None,add=None,extra=None,title=None,dry=None,gas=None):
        old,cat,w,g=db.execute('select name,catalyst,water_sensitive,releases_gas from reactions where id=?',(i,)).fetchone()
        a,b=get(i)
        a=(left or a)| (extra or {})
        b=(right or b)| (add or {})
        assert set(a)|set(b)<=names.keys(),(i,(set(a)|set(b))-names.keys())
        w=w if dry is None else int(dry)
        assert not (w and 'O' in a),i
        name=title or old
        if cat=='acid:general' and sulfur in a:cat=None
        db.execute('insert into balance_patch values (?,?)',(old,name))
        db.execute('update reactions set name=?,reactant_count=?,reactants_json=?,products_json=?,catalyst=?,water_sensitive=?,releases_gas=? where id=?',
                (name,len(a),dump(a),dump(b),cat,w,g if gas is None else int(gas),i))
        index(i,a)
    def follow(title,left,right,gas=False):
        if db.execute('select 1 from reactions where name=?',(title,)).fetchone():return
        assert set(left)|set(right)<=names.keys(),(title,set(left)|set(right))
        for r,p in db.execute("select reactants_json,products_json from reactions where catalyst is null and reactant_count=?",(len(left),)):
            if json.loads(r)==left and json.loads(p)==right:return
        c=db.execute("""insert into reactions(name,reactant_count,reactants_json,products_json,catalyst,
             water_sensitive,min_temp_k,max_temp_k,base_rate,yield_ratio,enthalpy_kj,releases_gas,source)
             values(?,?,?,?,null,0,195.15,400,0.14,1,-20,?,'builtin')""",
             (title,len(left),dump(left),dump(right),int(gas)))
        index(c.lastrowid,left)
    def first(i):
        return next(iter(get(i)[1]))
    def replace(i,prior,new):
        b=get(i)[1]; b[new]=b.pop(prior)
        change(i,right=b)
    def anion(sm):
        m=Chem.RWMol(Chem.MolFromSmiles(sm))
        o=m.GetSubstructMatch(Chem.MolFromSmarts('[OH]'))[0]
        m.GetAtomWithIdx(o).SetFormalCharge(-1)
        return Chem.MolToSmiles(m)
    def label(sm):return names[sm].split(' (')[0]
    sulfur='O=S(=O)(O)O'
    ks='O=S(=O)([O-])[O-].[K+].[K+]'
    li='[Li+].[OH-]'
    na='[Na+].[OH-]'
    al='[OH][Al]([OH])[OH]'
    mg='[Mg+2].[Br-]'
    mgoh=compound(mg+'.[OH-]','碱式溴化镁')
    mgh=compound(mg+'.[Cl-]','氯溴化镁')
    borate=compound('[Na+].[B-](O)(O)(O)O','四羟基硼酸钠')
    for i in [15,16,130,131,132,133,134,284,711,712]:
        change(i,extra={'[BH4-].[Na+]':.25},right={first(i):1,borate:.25})
    for i in (21,262,263,264,466,467,468):change(i,add={mgoh:1})
    for i in (56,142):change(i,add={compound('O=C(O)c1cccc(Cl)c1','间氯苯甲酸'):1})
    for i in (66,67,68,69):change(i,add={'[Br-].[K+]':1})
    for i in (84,85,165,166,167):change(i,add={compound('[Br-].[NH4+]','溴化铵') if i==84 else '[Cl-].[NH4+]':1})
    for i in (94,95,96,97):change(i,add={'O=[PH](O)O':1})
    # Explicit sulfate medium and integer stoichiometry for the redox families.
    cs=compound('[Cr+3].[Cr+3].' + '.'.join(['O=S(=O)([O-])[O-]']*3),'硫酸铬(III)')
    ms=compound('[Mn+2].O=S(=O)([O-])[O-]','硫酸锰(II)')
    for i in (102,103,104,105,106,107,108,109,110,118):
        x=2 if i==102 else 1
        change(i,left={next(iter(get(i)[0])):3,'[O]=[Cr](=[O])=[O]':2*x,sulfur:3*x},
               right={first(i):3,cs:x,'O':3+3*x})
    for i in (323,324):
        x=2 if i==323 else 1
        change(i,extra={sulfur:4*x},right={first(i):3,ks:x,cs:x,'O':3+4*x})
    perm='[K+].[O]=[Mn](=[O])(=[O])[O-]'
    for i,e,h in [(59,8,0),(111,4,1),(112,4,1),(143,2,0),(145,2,0),(225,6,1),(226,12,2),(227,12,2),(228,6,1),(229,6,1)]:
        x=e//2
        change(i,left={next(iter(get(i)[0])):5,perm:2*x,sulfur:3*x},
               right={first(i):5,ks:x,ms:2*x,'O':3*x+5*h}|({'O=C=O':5} if i==226 else {}))
    change(445,extra={sulfur:3},right={ks:1,ms:2,'O=C=O':10,'O':8})
    change(125,add={'CC(=O)O':1,'O':1})
    for i in (135,136):change(i,add={'Cl[Zn]Cl':2})
    change(242,add={'[Cl-].[K+]':1})
    for i in (265,266,267,268):
        change(i,add={'[I-].[K+]' if i==266 else '[Br-].[K+]':1,compound('O=B[O-].[K+]','偏硼酸钾'):1,'O=C=O':1,'O':1},gas=True)
    for i in (305,306,307,308):change(i,extra={'O':1})
    change(334,add={compound('C[Si](C)(C)O','三甲基硅醇'):1})
    change(336,add={'C=C(C)C':1})
    change(339,add={'CBr':1})
    for i in (343,344):
        a,_=get(i);a['CCCC=O']=a.pop('CCC=O')
        change(i,left=a,title=db.execute('select name from reactions where id=?',(i,)).fetchone()[0].replace('丙醛','正丁醛'))
    change(357,right={compound('O=C1CCC2CCCCC2=C1','双环烯酮（Robinson 环化产物）'):1,'O':1})
    for i in (360,361):
        # Ammonia is regenerated in the overall equation.
        a,b=get(i);del a['N']
        change(i,left=a,title='Strecker 总反应（氨参与）制'+label(first(i)))
        db.execute("update reactions set catalyst='N' where id=?",(i,))
    change(368,left={'Nc1ccccc1':3,'OCC(O)CO':3,'O=[N+]([O-])c1ccccc1':1},
           right={'c1ccc2ncccc2c1':3,'O':11,'Nc1ccccc1':1})
    change(399,add={'FB(F)F':1})
    change(405,add={compound('O=C1NNC(=O)c2ccccc21','邻苯二甲酰肼'):1})
    change(434,add={compound('O=[Mn](=O)([O-])[O-].[K+].[K+]','锰酸钾'):1})
    change(446,add={'[Ag+].[Br-]':1})
    change(454,right={'CC[O-].[K+]':2,'[H][H]':1},title='金属钾与乙醇生成乙醇钾并放氢')
    change(543,right={'C1=CCCCC1':1,compound('C1CCC2=[NH+]CCCN2CC1.[Br-]','DBU 氢溴酸盐'):1})
    change(623,right={compound('CCOC(=O)C(CCC(C)=O)C(C)=O','2-乙酰基-5-氧代己酸乙酯'):1})
    for i in (635,636):replace(i,'CCOP(=O)(O)OCC',compound('CCOP(=O)([O-])OCC.[Na+]','磷酸二乙酯钠'))
    change(648,right={compound('c1ccc(C2CCOCO2)cc1','4-苯基-1,3-二氧六环'):1})
    for i,x in [(663,'I'),(664,'Br')]:replace(i,'Cl[Zn]Cl',compound('Br[Zn]'+x,'溴碘化锌' if i==663 else '溴化锌'))
    change(721,extra={'Cl':3},add={compound('Cl[Sn](Cl)(Cl)Cl','四氯化锡'):1},title='Stephen 还原制苯甲醛（含水解）')
    change(734,right={first(734):1,compound('O=P(O)(Cl)Cl','二氯磷酸'):1,'Cl':1})
    change(736,right={compound('c1ccc2c(c1)CCNC2','1,2,3,4-四氢异喹啉'):1,'O':1})
    for i in (759,760):
        change(i,extra={'O':2,'[BH4-].[Na+]':.25},add={borate:.25,'CC(=O)O':2})
    change(766,add={'O=P(c1ccccc1)(c1ccccc1)c1ccccc1':1,
                    compound('Br[P+](c1ccccc1)(c1ccccc1)c1ccccc1.[Br-]','溴化溴代三苯基鏻'):1})
    for i in (770,771):
        change(i,extra={'O':1},add={compound('CCCC[N+](CCCC)(CCCC)CCCC.[OH-]','氢氧化四丁铵'):1})
    replace(774,'C1=COCCC1',compound('OC1CCCCO1','四氢吡喃-2-醇'))
    for i in (857,858,859,860):
        change(i,add={compound(mg+('.CC[O-]' if i==860 else '.CC(C)[O-]'),'乙氧基溴化镁' if i==860 else '异丙氧基溴化镁'):1})
    for i in (861,862):change(i,add={mgh:1})
    for i in (863,865):replace(i,'[Cu]',compound('[Cu+].[OH-]','氢氧化亚铜（简化态）'))
    for i in (864,866):replace(i,'[Cu]',compound('CC(C)[O-].[Cu+]','异丙醇亚铜'))
    change(910,extra={'[BH4-].[Na+]':2.25,'CC[O+](CC)[B-](F)(F)F':3,'O':6},
           add={'OB(O)O':3,'CCOCC':3,'[H][H]':3,'F[B-](F)(F)F.[Na+]':2.25})
    # Explicit dry intermediates; never require water in a dry-only recipe.
    def stage(i,key,left,right,others=None,amount=1,gas=False):
        n=db.execute("select name from reactions where id=?",(i,)).fetchone()[0]
        change(i,right={key:amount}|(others or {}),title=n.split("制")[0].split(" (-")[0]+" · 生成"+label(key),
               gas=bool(others and '[H][H]' in others),dry=True)
        follow('后处理淬灭 · '+label(key),{key:1}|left,right,gas)
    for i in (20,*range(250,262),359,515,517,518,519,521,523,524,525,527,528,530,531,538):
        product=first(i)
        zinc=i==359
        lithium=i>=515
        acid=i in [250,251,252,253,515,519,521,523,528,531]
        charged='[Li+]' if lithium else '[Br-].[Zn+2]' if zinc else mg
        inter=compound(anion(product)+'.'+charged,label(product)+('锂盐' if lithium else '溴锌盐' if zinc else '溴镁盐'))
        coproduct=('[Cl-].[Li+]' if lithium else mgh) if acid else (
            li if lithium else compound('[Br-].[Zn+2].[OH-]','碱式溴化锌') if zinc else mgoh)
        stage(i,inter,{'Cl' if acid else 'O':1},{product:1,coproduct:1})
    for i in (516,520,522):
        b=get(i)[1]; aldehyde=next(s for s in b if s!='CNC')
        aminal=aldehyde.replace('O=C','CN(C)C([O-])') if aldehyde.startswith('O=') else aldehyde.replace('C=O','C([O-])N(C)C')
        stage(i,compound(aminal+'.[Li+]',label(aldehyde)+'半缩醛胺锂盐'),{'O':1},b|{li:1})
    stage(526,compound('CC([O-])([O-])c1ccccc1.[Li+].[Li+]','苯乙酮水合物二锂盐'),{'O':1},
          {'CC(=O)c1ccccc1':1,li:2},{'C':1})
    stage(767,compound('[Li][C]#Cc1ccccc1','苯乙炔锂'),{'O':1},{'C#Cc1ccccc1':1,li:1},
          {'CCCCBr':1,'CCCC':1,'[Br-].[Li+]':1})
    stage(642,compound('CC([O-])=C(C)[O-].[Na+].[Na+]','2,3-丁烯二醇二钠盐'),
          {'O':2},{'CC(=O)C(C)O':1,na:2},{'CC[O-].[Na+]':2})
    for i in (669,670,671,672,673):
        alkyl="C" if i in (669,671) else "CCCC"
        cu=compound(alkyl+"[Cu]",'甲基铜' if alkyl=='C' else '正丁基铜')
        if i>=671:replace(i,'[Cu]',cu)
        else:
            inter=compound(alkyl+'C1CCCC([O-])=C1.[Li+]',label(first(i))+'烯醇锂')
            stage(i,inter,{'O':1},{first(i):1,li:1},{cu:1})
        follow('有机铜水解淬灭 · '+label(cu),{cu:2,'O':1},{alkyl:2,'[Cu+].[Cu+].[O-2]':1},True)
    # Metal-containing coproducts are formula-unit bookkeeping, not coordination models.
    lao=compound('[Li+].[Al+3].[O-2].[O-2]','铝酸锂（计量式）')
    change(197,add={lao:.5})
    for i in (194,195,196):
        x="OCc1ccccc1" if i!=196 else "OCC"
        y=x if i==194 else "OCC"
        inter=compound(f'[Li+].[Al-]({x})({x})({y}){y}',('四苄氧基' if i==194 else '二苄氧基二乙氧基' if i==195 else '四乙氧基')+'铝酸锂')
        old=get(i)[1]
        workup={k:v*(4 if i==194 else 2) for k,v in old.items()}|{li:1,al:1}
        stage(i,inter,{'O':4},workup,{lao:.5,'[H][H]':1} if i==194 else {},.25 if i==194 else .5)
        if i==194:
            db.execute("update reactions set reactants_json=? where id=194",(dump(get(i)[0]|{'[AlH4-].[Li+]':.75}),))
    change(853,left=get(196)[0],right=get(196)[1],title="乙酸乙酯还原 · 生成四乙氧基铝酸锂",dry=True)
    db.execute("update reactions set enthalpy_kj=-120 where id=853")
    for i in (708,709,710):
        x='CC(C)C[Al](CC(C)C)'+{708:'OC(OCC)c1ccccc1',709:'OC(OCC)C',710:'N=Cc1ccccc1'}[i]
        stage(i,compound(x,label(first(i))+('亚胺铝中间体' if i==710 else '半缩醛铝中间体')),
              {'O':4 if i==710 else 3},get(i)[1]|{al:1,'CC(C)C':2},gas=True)
    for i in (722,723,724,725):
        aldehyde=first(i)
        cation=aldehyde.replace('O=C','C[N+](C)=C') if aldehyde.startswith('O=') else aldehyde.replace('C=O','C=[N+](C)C')
        inter=compound(cation+'.O=P([O-])(Cl)Cl',label(aldehyde)+'前体亚胺鎓盐')
        stage(i,inter,{'O':3},{aldehyde:1,'CNC':1,'Cl':2,'O=P(O)(O)O':1},{'Cl':1})
    for i in (905,906):
        ion=mg if i==905 else '[Li+]'
        inter=compound('CO[B-](OC)(OC)c1ccccc1.'+ion,'苯基三甲氧基硼酸'+('溴镁盐' if i==905 else '锂盐'))
        a,b=get(i);del a['O']
        change(i,left=a,right={inter:1},title='苯硼酸前体 · '+label(inter),dry=True)
        follow('硼酸盐水解淬灭 · '+label(inter),{inter:1,'O':3},{'OB(O)c1ccccc1':1,'CO':3,(mgoh if i==905 else li):1})
    assert db.execute("select count(*) from balance_patch").fetchone()[0]==160
if __name__=="__main__":
    if Path(sys.argv[2]).exists(): raise FileExistsError(sys.argv[2])
    shutil.copyfile(sys.argv[1],sys.argv[2])
    with sqlite3.connect(sys.argv[2]) as db:
        balance(db)
        print(db.execute("select count(*) from balance_patch").fetchone())

