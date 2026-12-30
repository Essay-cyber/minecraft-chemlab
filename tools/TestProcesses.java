import com.yourmod.chemlab.core.chemistry.FlaskProcesses;
import com.yourmod.chemlab.core.chemistry.FlaskProcesses.*;
import com.yourmod.chemlab.core.chemistry.ReactionEquilibrium;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.live.PureJavaSmilesLayout;
import com.yourmod.chemlab.core.model.*;
import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.client.tooltip.MoleculeGraph2D;
import java.sql.*;
import java.util.*;

public class TestProcesses {
    static ReactionRecord rule(String from,String to) {
        return new ReactionRecord(1,"中和",Map.of(from,1.),Map.of(to,1.),null,false,200,400,.1,1.,-1.,false,"test");
    }
    static void checkLabels(String json) {
        var nodes=MoleculeGraph2D.parseCached(json).atoms();
        assert nodes.stream().anyMatch(n->"P⁺".equals(n.displayLabel())):nodes;
        assert nodes.stream().anyMatch(n->"Br⁻".equals(n.displayLabel())):nodes;
        assert nodes.stream().noneMatch(n->"BrH".equals(n.displayLabel()));
    }
    public static void main(String[] args) throws Exception {
        var a=rule("A","X"); var b=rule("A","Y"); var c=rule("B","Z");
        assert !FlaskProcesses.compatible(List.of(a),a);
        assert !FlaskProcesses.compatible(List.of(a),rule("X","A"));
        for(boolean reverse:List.of(false,true)) {
            var m=new Mixture();
            m.addSpecies("A",.4,300);
            m.addSpecies("B",.5,300);
            var plan=new ArrayList<>(List.of(new Request(a,.2),new Request(b,.6),new Request(c,.3)));
            if(reverse)Collections.reverse(plan);
            var result=FlaskProcesses.commit(m,plan,s->false);
            assert result.running().size()==3;
            assert Math.abs(m.getMoles("X")-.1)<1e-10 && Math.abs(m.getMoles("Y")-.3)<1e-10;
            assert m.getMoles("A")==0 && Math.abs(m.getMoles("B")-.2)<1e-10;
            assert Math.abs(m.getTotalMoles()-.9)<1e-10;
        }
        System.out.println("Shared reactants, reversed order, parallel reactions and conservation OK");
        var liquids=List.of(new Liquid("CCCCCC",1.5,341.85),new Liquid("CC(C)O",.45,355.75));
        double bp=FlaskProcesses.bubblePoint(liquids);
        assert bp>341.85 && bp<355.75;
        var vapor=FlaskProcesses.vapor(liquids,360.45,.012,1.);
        assert vapor.size()==2 && vapor.get("CCCCCC")>.012*1.5/1.95;
        assert Math.abs(vapor.values().stream().mapToDouble(Double::doubleValue).sum()-.012)<1e-10;
        System.out.println("Vapor at 87.3 C "+vapor+" bubble K "+bp);
        var db=ChemDatabase.getInstance();
        var field=ChemDatabase.class.getDeclaredField("connection"); field.setAccessible(true);
        String key="CCOC(=O)C[P+](CC)(CC)CC.[Br-]";
        try(var conn=DriverManager.getConnection("jdbc:sqlite:"+args[0])){
            field.set(db,conn);
            try(var rs=conn.createStatement().executeQuery("select graph_2d from compounds where smiles='"+key+"'")){
                assert rs.next();checkLabels(rs.getString(1));
            }
            // An existing player recipe may already use the first new bundled id.
            try(var st=conn.createStatement()) {
                st.executeUpdate("""
                    insert into reactions select 3554,'local-test',reactant_count,reactants_json,products_json,
                    catalyst,water_sensitive,min_temp_k,max_temp_k,base_rate,yield_ratio,enthalpy_kj,releases_gas,
                    'user' from reactions where id=1
                    """);
                st.executeUpdate("insert into reaction_reactants select reactant_smiles,3554 from reaction_reactants where reaction_id=1");
                st.executeUpdate("""
                    insert into reactions values(3555,'unbalanced-cache',1,'{"CCCC=O":1}','{"CCCCO":1}',null,
                    0,200,400,.1,1,0,0,'live_java')
                    """);
                st.executeUpdate("insert into reaction_reactants values('CCCC=O',3555)");
            }
            for(String method:List.of("initSchema","migrateInorganicMetalReagentsIfNeeded","migrateInorganicMetalReagentsIfNeeded")){
                var op=ChemDatabase.class.getDeclaredMethod(method);op.setAccessible(true);op.invoke(db);
            }
            try(var rs=conn.createStatement().executeQuery("select count(*) from reactions where (id=3554 and name='local-test') or (id=3555 and name='unbalanced-cache')")) {
                assert rs.next() && rs.getInt(1)==2;
            }
            assert db.queryExecutableReactions(Set.of("CCCC=O"),Set.of(),300,false).stream()
                    .noneMatch(r->r.name().equals("unbalanced-cache"));
            try(var rs=conn.createStatement().executeQuery("select count(*) from reactions where source='builtin'")) {
                assert rs.next() && rs.getInt(1)==3798;
            }
            checkLabels(db.getCompound(key).orElseThrow().graph2d());
            checkLabels(PureJavaSmilesLayout.generateGraph2DJson(PureJavaSmilesLayout.parseSmiles(key)));
            System.out.println("P+ Br- labels before/after upgrade and live OK "+Arrays.toString(db.getStats()));
            var mix=new Mixture();
            for(String item:List.of("CC(C)[O-].[Li+]","O","CI","c1ccncc1","CCCCCC"))mix.addSpecies(item,1.,300);
            var selected=new ArrayList<ReactionRecord>();
            var requests=new ArrayList<Request>();
            for(var r:db.queryExecutableReactions(mix.getPresentSpecies(),Set.of(),300,true)){
                var eval=ReactionEquilibrium.evaluate(r,mix,CondenserType.LIEBIG,true);
                if(eval.status()!=ReactionEquilibrium.Status.CAN_PROCEED || !FlaskProcesses.compatible(selected,r))continue;
                double dx=ReactionEquilibrium.computeEffectiveStepExtent(r,eval,ReactionEquilibrium.computeMaxStoichExtent(r,mix),
                        300,mix.getPressurePa(),CondenserType.LIEBIG,false,StirBarShape.NONE,0,FlaskProcesses.availability(r,mix));
                selected.add(r);requests.add(new Request(r,dx,eval.equilibriumK()));
            }
            var ran=FlaskProcesses.commit(mix,requests,s->false);
            System.out.println(ran.running().stream().map(ReactionRecord::name).toList());
            assert mix.getMoles("CC(C)O")>0 && mix.getMoles("C[n+]1ccccc1.[I-]")>0;
            assert mix.getMoles("CC(C)O")==mix.getMoles("[Li+].[OH-]");
            assert db.queryExecutableReactions(Set.of("Nc1ccccc1","Cl","O=NO"),Set.of(),293.14,true).size()>0;
            assert db.queryExecutableReactions(Set.of("Nc1ccccc1","Cl","O=NO"),Set.of(),293.16,true).isEmpty();
        }
    }
}
