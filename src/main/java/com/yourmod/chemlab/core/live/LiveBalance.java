package com.yourmod.chemlab.core.live;

import java.util.HashMap;
import java.util.Map;

/** Validate predicted equations before reuse or persistence. No network access. */
public final class LiveBalance {
    private LiveBalance() {}

    public static boolean balanced(Map<String,Double> left, Map<String,Double> right) {
        Map<String,Double> diff=new HashMap<>();
        try {
            return count(diff,left,1) && count(diff,right,-1)
                    && diff.values().stream().allMatch(v->Math.abs(v)<1e-7);
        } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
            return false;
        }
    }

    private static boolean count(Map<String,Double> diff, Map<String,Double> terms,int sign) {
        if (terms==null || terms.isEmpty()) return false;
        for (var e:terms.entrySet()) {
            Double coefficient=e.getValue();
            if (coefficient==null || !(coefficient>0) || !Double.isFinite(coefficient)
                    || e.getKey()==null || e.getKey().isBlank()) return false;
            double n=sign*coefficient;
            var g=PureJavaSmilesLayout.parseSmiles(e.getKey());
            if (g==null || g.atoms.isEmpty()) return false;
            for (var atom:g.atoms) {
                diff.merge(atom.symbol,n,Double::sum);
                diff.merge("H",n*g.implicitHydrogens(atom.id),Double::sum);
                diff.merge("charge",n*atom.charge,Double::sum);
            }
        }
        return true;
    }
}