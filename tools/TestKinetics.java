import com.yourmod.chemlab.core.chemistry.FlaskProcesses;
import com.yourmod.chemlab.core.chemistry.FlaskProcesses.Request;
import com.yourmod.chemlab.core.live.*;
import com.yourmod.chemlab.core.model.Mixture;
import java.util.*;
import com.yourmod.chemlab.core.chemistry.ReactionEquilibrium;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.CondenserType;

public class TestKinetics {
    static Set<String> predict(String... s) {
        var keys=new LinkedHashSet<>(List.of(s));
        var r=PureJavaOrganicEngine.predict(keys,Set.of("Pd/C"),340,keys.contains("O")).orElseThrow();
        assert LiveBalance.balanced(r.reactants(),r.products()):r;
        System.out.println(r.name()+" "+r.products());
        return r.products().keySet();
    }
    public static void main(String[] args) {
        var ester=new ReactionRecord(1,"ester",Map.of("A",1.,"B",1.),Map.of("E",1.,"O",1.),
                "acid:fischer_esterification",false,200,400,.1,1.,-1.,false,"test");
        var water=new Mixture();
        for(String s:List.of("A","B","E","O")) water.addSpecies(s,1.,300);
        var regular=ReactionEquilibrium.evaluate(ester,water,CondenserType.LIEBIG,true);
        var trap=ReactionEquilibrium.evaluate(ester,water,CondenserType.DEAN_STARK,true);
        assert regular.equilibriumK()==4. && regular.equals(trap);
        water.consumeSpecies("O",.5);
        assert ReactionEquilibrium.evaluate(ester,water,CondenserType.DEAN_STARK,true).driveFactor()>trap.driveFactor();
        var a=TestProcesses.rule("A","B");
        var b=TestProcesses.rule("A","C");
        var d=TestProcesses.rule("D","E");
        for(boolean reverse:List.of(true,false)){
            var m=new Mixture();
            assert FlaskProcesses.availability(a,m)==0;
            m.addSpecies("A",1,300);
            double full=FlaskProcesses.availability(a,m);
            m.addSpecies("D",9,300);
            double diluted=FlaskProcesses.availability(a,m);
            assert diluted>0 && diluted<full;
            var small=new Mixture();
            small.addSpecies("A",.001,300);
            small.addSpecies("D",.009,300);
            assert Math.abs(diluted-FlaskProcesses.availability(a,small))<1e-10;
            var plan=new ArrayList<>(List.of(new Request(a,.49,1),new Request(b,.49,1),new Request(d,.2,1.)));
            if(reverse) Collections.reverse(plan);
            var batch=FlaskProcesses.commit(m,plan,s->false);
            double q=m.getMoles("B")/m.getMoles("A");
            assert q<=.98500001 && q>.98499:q;
            assert Math.abs(m.getMoles("C")-m.getMoles("B"))<1e-10;
            assert Math.abs(m.getMoles("E")-.2)<1e-10;
            assert Math.abs(m.getTotalMoles()-10)<1e-10;
            assert batch.running().size()==3;
            FlaskProcesses.commit(m,List.of(new Request(a,.001,1),new Request(b,.1)),s->false);
            assert m.getMoles("C")>m.getMoles("B");
            FlaskProcesses.commit(small,List.of(new Request(a,1e-8)),s->false);
            assert small.getMoles("B")==1e-8;
            System.out.println("Availability "+full+" -> "+diluted+", coupled Q "+q);
        }
        assert !LiveBalance.balanced(Map.of("CC=O",1.),Map.of("CCO",1.));
        assert !LiveBalance.balanced(Map.of("[Na+]",1.),Map.of("[Na]",1.));
        for(String reagent:List.of("[BH4-].[Na+]","[AlH4-].[Li+]")) {
            var mid=predict("CCCC=O",reagent).iterator().next();
            assert predict(mid,"O").contains("CCCCO");
        }
        assert predict("CCCC=O","[BH4-].[Na+]","O").contains("CCCCO");
        for(String oxidant:List.of("[K+].[O]=[Mn](=[O])(=[O])[O-]","[O]=[Cr](=[O])=[O]")){
            for(String s:List.of("CCCCO","CCC(C)O","CCCC=O")) predict(s,oxidant,"O=S(=O)(O)O");
        }
        for(String base:List.of("O=C([O-])[O-].[K+].[K+]","[Na+].[OH-]"))
            assert predict("Brc1ccccc1","OB(O)c1ccccc1",base).contains(base.contains("[K+]")?"[Br-].[K+]":"[Br-].[Na+]");
    }
}
