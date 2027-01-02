package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.core.model.ChemModels.ReactionRecord;
import com.yourmod.chemlab.core.model.Mixture;
import java.util.*;
import java.util.function.Predicate;

/** One second of flask simulation. All requests are calculated before changing inventory. */
public final class FlaskProcesses {
    private FlaskProcesses() {}
    public record Request(ReactionRecord reaction, double extent, double kEq) {
        public Request(ReactionRecord r,double extent) { this(r,extent,Double.POSITIVE_INFINITY); }
        boolean reversible() { return Double.isFinite(kEq) && kEq>0; }
    }
    public record Batch(List<ReactionRecord> running, double heatJ, double gasMol) {}

    public static boolean compatible(List<ReactionRecord> selected, ReactionRecord next) {
        for (var r : selected) {
            if (ReactionEquilibrium.isReversePair(r,next)) return false;
            if (r.reactants().equals(next.reactants()) && r.products().equals(next.products())) return false;
            // The legacy overall equation and its explicit nitrite step describe one pathway.
            if (next.name().startsWith("芳胺重氮化") && next.reactants().containsKey("O=N[O-].[Na+]")
                    && r.products().containsKey("O=NO")) return false;
            if (r.name().startsWith("强碱水解淬灭") && next.reactants().containsKey("O")
                    && r.reactants().equals(next.reactants())) return false;
            // 卤仿/强碱一锅卡宾捕获与“单独生成裸卡宾”属于同一机理路径，禁止同锅并发分流
            boolean rOnePotHaloform = r.reactants().size() >= 3
                    && (r.reactants().containsKey("ClC(Cl)Cl") || r.reactants().containsKey("BrC(Br)Br"));
            boolean nextBareCarbeneGen = next.products().containsKey("Cl[C]Cl") || next.products().containsKey("Br[C]Br");
            if (rOnePotHaloform && nextBareCarbeneGen) return false;
            // 当存在任何卡宾一锅法或显式卡宾捕获反应时，抑制“卡宾水解失活/无捕获剂二聚失活”并行抢料
            boolean rCarbeneCapture = rOnePotHaloform
                    || (!r.name().contains("失活") && (r.reactants().containsKey("Cl[C]Cl")
                        || r.reactants().containsKey("Br[C]Br") || r.reactants().containsKey("[CH2]")
                        || r.reactants().containsKey("[CH]C(=O)OCC")));
            boolean nextCarbeneDecay = (next.name().contains("失活") || next.name().contains("二聚失活"))
                    && (next.reactants().containsKey("Cl[C]Cl") || next.reactants().containsKey("Br[C]Br")
                        || next.reactants().containsKey("[CH2]") || next.reactants().containsKey("[CH]C(=O)OCC"));
            if (rCarbeneCapture && nextCarbeneDecay) return false;
        }
        return true;
    }

    /** Saturating availability estimate, not a measured rate law. Equal dilution
     * of every species leaves the composition unchanged. Solvent dilution slows
     * the channel. Stoichiometric coefficients are not kinetic orders. */
    public static double availability(ReactionRecord r, Mixture m) {
        return availability(r, m, null);
    }

    /** Multi-phase aware availability: excludes headspace gas / insoluble solids from liquid denominator. */
    public static double availability(ReactionRecord r, Mixture m,
                                      @javax.annotation.Nullable ReactorPhaseModel.PhaseSnapshot snap) {
        if (m == null || r.reactants().isEmpty()) return 0;
        double denom;
        if (snap != null) {
            if (snap.hasLiquid()) {
                double reactantLiq = 0.0;
                for (String s : r.reactants().keySet()) {
                    reactantLiq += snap.liquidMolesOf(s);
                }
                denom = Math.max(snap.liquidMoles(), reactantLiq);
            } else {
                boolean anySolid = false;
                for (String s : r.reactants().keySet()) {
                    if (snap.solidMolesOf(s) > Mixture.EPSILON_MOLES) {
                        anySolid = true;
                        break;
                    }
                }
                denom = anySolid ? (snap.solidMoles() + snap.gasMoles()) : snap.gasMoles();
            }
        } else {
            denom = m.getTotalMoles();
        }
        if (denom <= 0) return 0;
        double logFactor=0;
        int count=0;
        for (String s:r.reactants().keySet()) {
            double x=m.getMoles(s)/denom;
            if (!(x>0)) return 0;
            x = Math.min(1.0, x);
            logFactor+=Math.log(x/(0.08+x));
            count++;
        }
        return Math.min(1.0,1.16*Math.exp(logFactor/count));
    }

    private static void accumulate(Map<String,Double> delta, ReactionRecord r, double dx) {
        r.reactants().forEach((s,k)->delta.merge(s,-k*dx,Double::sum));
        r.products().forEach((s,k)->delta.merge(s,k*dx,Double::sum));
    }

    private static int root(int[] parent,int i) {
        while (parent[i]!=i) {
            parent[i]=parent[parent[i]];
            i=parent[i];
        }
        return i;
    }

    // Nonzero net coefficients couple channels through a shared species.
    // Channels changing total moles are also linked by the mole-fraction denominator.
    // Other independent sets get their own step lengths.
    private static void limitEquilibria(Mixture mix,List<Request> req,double[] dx,
                                        @javax.annotation.Nullable ReactorPhaseModel.PhaseSnapshot snap,
                                        boolean sealed) {
        Map<String,Double> fixed=new HashMap<>();
        for (int i=0;i<dx.length;i++) if (!req.get(i).reversible() && dx[i]>0)
            accumulate(fixed,req.get(i).reaction(),dx[i]);
        int[] parent=new int[dx.length];
        Map<String,Integer> owner=new HashMap<>();
        for (int i=0;i<dx.length;i++) {
            Request step=req.get(i);
            if (!step.reversible() || dx[i]<=0) continue;
            if (ReactionEquilibrium.logQ(step.reaction(),mix,fixed,Map.of(),0,snap,sealed)>=Math.log(step.kEq()*0.985)) {
                dx[i]=0;
                continue;
            }
            parent[i]=i;
            Map<String,Double> unit=new HashMap<>();
            accumulate(unit,step.reaction(),1.);
            if (Math.abs(unit.values().stream().mapToDouble(Double::doubleValue).sum())>1e-12)
                unit.put("",1.); // reserved link for the denominator
            for (var e:unit.entrySet()) if (Math.abs(e.getValue())>1e-12) {
                Integer prev=owner.putIfAbsent(e.getKey(),i);
                if (prev!=null) parent[root(parent,i)]=root(parent,prev);
            }
        }
        Map<Integer,List<Integer>> groups=new HashMap<>();
        for (int i=0;i<dx.length;i++) if (req.get(i).reversible() && dx[i]>0)
            groups.computeIfAbsent(root(parent,i),k->new ArrayList<>()).add(i);
        for (var group:groups.values()) {
            Map<String,Double> moving=new HashMap<>();
            for (int i:group) accumulate(moving,req.get(i).reaction(),dx[i]);
            double scale=1;
            for (int i:group) {
                Request step=req.get(i);
                double target=Math.log(step.kEq()*0.985);
                if (ReactionEquilibrium.logQ(step.reaction(),mix,fixed,moving,1,snap,sealed)<=target) continue;
                double lo=0,hi=1;
                for (int iter=0;iter<26;iter++) {
                    double mid=(lo+hi)/2;
                    if (ReactionEquilibrium.logQ(step.reaction(),mix,fixed,moving,mid,snap,sealed)<=target) lo=mid;
                    else hi=mid;
                }
                scale=Math.min(scale,lo);
            }
            // Check the joint endpoint again for nonmonotone quotients.
            while (scale>0 && !safe(group,req,mix,fixed,moving,scale,snap,sealed))
                scale=scale<1e-10?0:scale/2;
            for (int i:group) dx[i]*=scale;
        }
    }

    private static boolean safe(List<Integer> group,List<Request> req,Mixture mix,
                                Map<String,Double> fixed,Map<String,Double> moving,double scale,
                                @javax.annotation.Nullable ReactorPhaseModel.PhaseSnapshot snap,
                                boolean sealed) {
        for (int i:group) {
            Request step=req.get(i);
            if (ReactionEquilibrium.logQ(step.reaction(),mix,fixed,moving,scale,snap,sealed)>Math.log(step.kEq()*0.985))
                return false;
        }
        return true;
    }

    public static Batch commit(Mixture mix, List<Request> requests, Predicate<String> gas) {
        return commit(mix, requests, gas, null, false);
    }

    public static Batch commit(Mixture mix, List<Request> requests, Predicate<String> gas,
                               @javax.annotation.Nullable ReactorPhaseModel.PhaseSnapshot snap) {
        return commit(mix, requests, gas, snap, false);
    }

    public static Batch commit(Mixture mix, List<Request> requests, Predicate<String> gas,
                               @javax.annotation.Nullable ReactorPhaseModel.PhaseSnapshot snap,
                               boolean sealed) {
        Map<String,Double> demand = new HashMap<>();
        for (var request : requests) {
            if (!(request.extent()>0) || !Double.isFinite(request.extent())) continue;
            request.reaction().reactants().forEach((s,k)->demand.merge(s,k*request.extent(),Double::sum));
        }
        Map<String,Double> net = new TreeMap<>();
        List<ReactionRecord> running = new ArrayList<>();
        double heat=0, gasMol=0;
        double[] extents=new double[requests.size()];
        for (int i=0;i<extents.length;i++) {
            var request=requests.get(i);
            var r=request.reaction();
            if (!(request.extent()>0) || !Double.isFinite(request.extent())) continue;
            double scale=1;
            for (String s:r.reactants().keySet()) {
                double total=demand.get(s);
                if (total>0) scale=Math.min(scale,mix.getMoles(s)/total);
            }
            extents[i]=request.extent()*scale;
        }
        if (requests.stream().anyMatch(Request::reversible)) limitEquilibria(mix,requests,extents,snap,sealed);
        for (int i=0;i<extents.length;i++) {
            var r=requests.get(i).reaction();
            double dx=extents[i];
            if (!(dx>0)) continue;
            running.add(r);
            accumulate(net,r,dx);
            heat-=r.enthalpyKjMol()*1000*dx;
            if (r.releasesGas()) {
                for (var p:r.products().entrySet()) if (gas.test(p.getKey())) gasMol+=p.getValue()*dx;
            }
        }
        mix.applyReactionDelta(net);
        return new Batch(List.copyOf(running),heat,gasMol);
    }

    public record Liquid(String smiles, double mol, double bpK) {}
    // Ideal solution approximation using pressure-adjusted pure boiling points.
    private static double relativePressure(double t,double bp) {
        return Math.exp(Math.max(-40, Math.min(15, 10.6*(1-bp/t))));
    }
    public static double bubblePoint(List<Liquid> liquids) {
        if (liquids.isEmpty()) return 1500;
        double lo=Double.MAX_VALUE, hi=0, total=0;
        for (var l:liquids) {
            lo=Math.min(lo,l.bpK()); hi=Math.max(hi,l.bpK()); total+=l.mol();
        }
        for (int i=0; i<20 && hi-lo>0.01; i++) {
            double mid=(lo+hi)*0.5, p=0;
            for (var l:liquids) p+=l.mol()*relativePressure(mid,l.bpK());
            if (p<total) lo=mid; else hi=mid;
        }
        return (lo+hi)*0.5;
    }

    /** A shared vapor flow budget prevents the number of components multiplying heater power.
     *  Uses log-sum-exp Fenske relative-volatility weighting (selectivity = theoretical plates)
     *  so high-plate Vigreux columns cleanly separate close-boiling mixtures without overflow. */
    public static Map<String,Double> vapor(List<Liquid> liquids,double t,double budget,double selectivity) {
        if (liquids.isEmpty() || budget<=0) return Map.of();
        double[] logP = new double[liquids.size()];
        double maxLogP = Double.NEGATIVE_INFINITY;
        for (int i=0; i<liquids.size(); i++) {
            var l = liquids.get(i);
            logP[i] = selectivity * Math.max(-40.0, Math.min(15.0, 10.6 * (1.0 - l.bpK() / t)));
            if (l.mol() > 0 && logP[i] > maxLogP) maxLogP = logP[i];
        }
        if (!Double.isFinite(maxLogP)) return Map.of();
        Map<String,Double> out=new LinkedHashMap<>();
        double sum=0;
        for (int i=0; i<liquids.size(); i++) {
            var l = liquids.get(i);
            double weight = l.mol() * Math.exp(Math.max(-700.0, logP[i] - maxLogP));
            sum += weight;
            out.put(l.smiles(), weight);
        }
        if (sum<=0) return Map.of();
        for (var l:liquids) {
            double mol=Math.min(l.mol(),budget*out.get(l.smiles())/sum);
            if (mol<=Mixture.EPSILON_MOLES) out.remove(l.smiles());
            else out.put(l.smiles(),mol);
        }
        return out;
    }
}
