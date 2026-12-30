import com.yourmod.chemlab.core.live.PureJavaOrganicEngine;
import java.util.*;
public class TestFlask {
    static Set<String> react(String... s){
        var r=PureJavaOrganicEngine.predict(new LinkedHashSet<>(List.of(s)),Set.of(),288.65,List.of(s).contains("O")).orElseThrow();
        assert com.yourmod.chemlab.core.live.LiveBalance.balanced(r.reactants(),r.products()):r;
        System.out.println(r.products());
        return r.products().keySet();
    }
    public static void main(String[] args) {
        for(String s:List.of("CC(Cl)C=C","CCOC(=O)CBr","CCCCCCCCBr")){
            String salt=react(s,"CCP(CC)CC").iterator().next();
            assert salt.contains("[P+]");
            assert react(salt,"[Li][C](C)(C)C").stream().anyMatch(x->x.contains("=P"));
        }
        assert react("CI","c1ccncc1").contains("C[n+]1ccccc1.[I-]");
        assert react("Nc1ccccc1","O=NO","Cl").contains("N#[N+]c1ccccc1.[Cl-]");
        assert react("CC(C)[O-].[Li+]","O").contains("CC(C)O");
        assert react("CCCCBr","[Ag+].[O-][N+](=O)[O-]","O").contains("CCCCO");
        for(String s:List.of("C=CCl","Clc1ccccc1","CC(=O)Cl","CC(C)(C)Br"))
            assert PureJavaOrganicEngine.predict(Set.of(s,"CCP(CC)CC"),Set.of(),298,false).isEmpty();
        assert react("Cl","O=N[O-].[Na+]").contains("O=NO");
    }
}
