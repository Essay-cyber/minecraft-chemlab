import com.yourmod.chemlab.core.db.ChemDatabase;
import java.sql.*;
import java.util.*;
public class TestUpgrade {
  public static void main(String[] args) throws Exception {
    var db=ChemDatabase.getInstance();
    var f=ChemDatabase.class.getDeclaredField("connection");
    f.setAccessible(true);
    try(var c=DriverManager.getConnection("jdbc:sqlite:"+args[0])){
      f.set(db,c);
      for(String method:List.of("initSchema","migrateInorganicMetalReagentsIfNeeded","migrateInorganicMetalReagentsIfNeeded")){
        var m=ChemDatabase.class.getDeclaredMethod(method);
        m.setAccessible(true); m.invoke(db);
      }
      System.out.println(Arrays.toString(db.getStats()));
      var first=db.queryExecutableReactions(Set.of("Nc1ccccc1","Cl","O=N[O-].[Na+]"), Set.of(),275,true).get(0);
      assert first.products().containsKey("O=NO") : first;
      for(var s:List.of(Set.of("Cl","Nc1ccccc1","O=NO"),Set.of("CCP(CC)CC","C=CC(C)Cl","[Li][C](C)(C)C","CCCCC"),Set.of("CI","CCOCC","c1ccncc1"),Set.of("CC(C)[O-].[Li+]","O"),Set.of("CCBr","[Ag+].[O-][N+](=O)[O-]"),Set.of("Cl","[Na+].[OH-]"))){
        System.out.println(db.queryExecutableReactions(s,Set.of(),s.contains("O=NO")?288.65:298,s.contains("O")).get(0).products());
      }
    }
  }
}
