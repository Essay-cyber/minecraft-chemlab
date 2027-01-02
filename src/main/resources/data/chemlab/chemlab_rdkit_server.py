#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ChemLab 本地 RDKit SMARTS 通用有机反应推演与 2D 坐标实时服务 (v28 全机理精确配平版)
- 仅依赖 Python 标准库 + RDKit（零额外框架依赖，内存占用 ~55 MB）
- 端点：
    GET  /health     返回服务状态、RDKit 版本与已编译模板数
    POST /compound   输入 {"smiles": "..."} 返回规范化 CompoundInfo + 2D 键线式 graph_2d
    POST /predict    输入 {"reactants": [...], "catalysts": [...], "temp_k": 350.0, "has_water": false}
                     基于九大有机反应机理 230+ 条精确配平 SMARTS 模板实时推演产物与全部新化合物 2D 坐标
"""

import argparse
import json
import math
import os
import sqlite3
import sys
from collections import Counter
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import rdkit
from rdkit import Chem, RDLogger
from rdkit.Chem import AllChem, Descriptors, rdChemReactions, rdMolDescriptors
try:
    from rdkit.Chem.MolStandardize import rdMolStandardize as _rdMolStandardize
except Exception:
    _rdMolStandardize = None

RDLogger.DisableLog("rdApp.*")

# ==================== 与 AcidCatalysisRules.java 100% 对齐的催化判定 ====================
H2SO4 = "O=S(=O)(O)O"
HCL = "Cl"
HBR = "Br"
HCLO4 = "[O-][Cl+3]([O-])([O-])O"
HCLO4_ALT = "O=Cl(=O)(=O)O"
TFOH = "O=S(=O)(O)C(F)(F)F"
TSOH = "Cc1ccc(S(=O)(=O)O)cc1"
H3PO4 = "O=P(O)(O)O"
HBF4 = "F[B-](F)(F)F.[H+]"
TFA = "O=C(O)C(F)(F)F"
P4O10 = "O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3"

FISCHER_ACIDS = {H2SO4, TFOH, TSOH, HCL, HCLO4, HCLO4_ALT, HBF4}
ACYLATION_ACIDS = {H2SO4, H3PO4, TFOH, TSOH, HCLO4, HCLO4_ALT, HBF4}
NITRATION_ACIDS = {H2SO4, TFOH, HCLO4, HCLO4_ALT, HBF4}
DEHYDRATION_ACIDS = {H2SO4, H3PO4, P4O10, TFOH, TSOH}
SUBSTITUTION_ACIDS = {H2SO4, H3PO4, TFOH, TSOH}
HYDRATION_ACIDS = {H2SO4, H3PO4, TFOH, HCLO4, HCLO4_ALT, HBF4}
HYDROLYSIS_ACIDS = {H2SO4, HCL, H3PO4, TFOH, TSOH, HCLO4, HCLO4_ALT, HBF4, TFA}
GENERAL_STRONG_ACIDS = {H2SO4, HCL, HBR, HCLO4, HCLO4_ALT, TFOH, TSOH, H3PO4, HBF4, TFA}
STRONG_ACIDS = GENERAL_STRONG_ACIDS
ESTER_ACIDS = FISCHER_ACIDS
STRONG_BASES = {
    "[Na+].[OH-]", "[K+].[OH-]", "[Li+].[OH-]",
    "[Na+].[H-]", "[H-].[Na+]", "[H-].[K+]", "[K+].[H-]", "[H-].[Li+]", "[Li+].[H-]", "[Ca+2].[H-].[H-]",
    "[NH2-].[Na+]", "[Na+].[Na+].[O-2]",
    "CC[O-].[Na+]", "C[O-].[Na+]", "CC(C)(C)[O-].[K+]", "C1CCC2=NCCCN2CC1",
    "CC(C)[N-]C(C)C.[Li+]",
    "C[Si](C)(C)[N-][Si](C)(C)C.[Li+]",
    "C[Si](C)(C)[N-][Si](C)(C)C.[Na+]",
    "C[Si](C)(C)[N-][Si](C)(C)C.[K+]",
    "[Li][CH2]CCC", "[Li][C](C)(C)C", "[Li][CH](C)CC", "[Li][CH3]", "[Li][c]1ccccc1",
}
IONIC_HYDRIDES = {
    "[Na+].[H-]", "[H-].[Na+]", "[H-].[K+]", "[K+].[H-]",
    "[H-].[Li+]", "[Li+].[H-]", "[Ca+2].[H-].[H-]",
}
NON_NUCLEOPHILIC_BASES = {
    "CC(C)[N-]C(C)C.[Li+]",
    "C[Si](C)(C)[N-][Si](C)(C)C.[Li+]",
    "C[Si](C)(C)[N-][Si](C)(C)C.[Na+]",
    "C[Si](C)(C)[N-][Si](C)(C)C.[K+]",
    "CC(C)(C)[O-].[K+]", "C1CCC2=NCCCN2CC1",
    "[Li][C](C)(C)C",
} | IONIC_HYDRIDES
MILD_BASES = {
    "[Na+].[OH-]", "[K+].[OH-]", "[Li+].[OH-]",
    "CC[O-].[Na+]", "C[O-].[Na+]", "CC(C)(C)[O-].[K+]",
    "[Ca+2].[O-2]", "[Ca+2].[OH-].[OH-]", "[Mg+2].[O-2]", "[Ca+2].O=C([O-])[O-]",
    "O=C([O-])[O-].[Na+].[Na+]", "O=C([O-])[O-].[K+].[K+]",
    "O=C([O-])O.[Na+]", "CCN(CC)CC", "CCN(C(C)C)C(C)C", "c1ccncc1", "c1c[nH]cn1",
    "C1CCNCC1", "C1CCNC1", "C1COCCN1", "CN(C)c1ccncc1", "C1CCC2=NCCCN2CC1",
}
WATER_SENSITIVE_LEWIS_CATS = {
    "AlCl3", "FeCl3", "FeBr3", "BF3",
    "Cl[Al](Cl)Cl", "Cl[Fe](Cl)Cl", "Br[Fe](Br)Br",
    "FB(F)F", "CC[O+](CC)[B-](F)(F)F", "ClB(Cl)Cl", "BrB(Br)Br", "IB(I)I",
}
# 兼容 reactions.db 既有的 22 个无机试剂主键（防止输出重复的非规范/规范无机化合物）
CANONICAL_TO_DB_KEY = {
    "O=C([O-])[O-].[Ca+2]": "[Ca+2].O=C([O-])[O-]",
    "[C-]#[C-].[Ca+2]": "[Ca+2].[C-]#[C-]",
    "[H-].[Na+]": "[Na+].[H-]",
    "O.[Ca+2].[Cl-].[Cl-]": "[Ca+2].[Cl-].[Cl-].O",
    "O=S(=O)([O-])[O-].[Mg+2]": "[Mg+2].[O-]S(=O)(=O)[O-]",
    "O.O=S(=O)([O-])[O-].[Mg+2]": "[Mg+2].[O-]S(=O)(=O)[O-].O",
    "O=S(=O)([O-])[O-].[Na+].[Na+]": "[Na+].[Na+].[O-]S(=O)(=O)[O-]",
    "O.O=S(=O)([O-])[O-].[Na+].[Na+]": "[Na+].[Na+].[O-]S(=O)(=O)[O-].O",
    "[Cl-].[Cl-].[Mg+2]": "[Mg+2].[Cl-].[Cl-]",
    "[Cl][Zn][Cl]": "Cl[Zn]Cl",
    "[Cl][Fe]([Cl])[Cl]": "Cl[Fe](Cl)Cl",
    "[Cl][Al]([Cl])[Cl]": "Cl[Al](Cl)Cl",
    "[Cl][Fe][Cl]": "Cl[Fe]Cl",
    "O=S(=O)([O-])[O-].[Cu+2]": "[Cu+2].[O-]S(=O)(=O)[O-]",
    "O.O=S(=O)([O-])[O-].[Cu+2]": "[Cu+2].[O-]S(=O)(=O)[O-].O",
    "[O]=[Mn]=[O]": "O=[Mn]=O",
    "[K+].[K+].[O]=[Cr](=[O])([O-])[O][Cr](=[O])(=[O])[O-]": "[K+].[K+].[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]",
    "[O]=[Cr][O][Cr]=[O]": "O=[Cr]O[Cr]=O",
    "O=[N+]([O-])[O-].[Ag+]": "[Ag+].[O-][N+](=O)[O-]",
    "[Cl][Sn][Cl]": "Cl[Sn]Cl",
    "[Cl][Sn]([Cl])([Cl])[Cl]": "Cl[Sn](Cl)(Cl)Cl",
    "[O]=[Cr](=[O])([O-])[Cl].c1cc[nH+]cc1": "O=[Cr](=O)([O-])Cl.[nH+]1ccccc1",
}


def _to_db_key(smi):
    return CANONICAL_TO_DB_KEY.get(smi, smi)
PD_CROSS_CATS = {"Pd(PPh3)4", "Pd(OAc)2", "PdCl2", "Pd/C", "Cl[Pd]Cl", "cat:pd_cross"}
HYDROGENATION_CATS = {"Pd/C", "Pd(PPh3)4", "Raney Ni", "cat:pd", "cat:raney_ni"}
LEWIS_FC_CATS = {
    "AlCl3", "FeCl3", "FeBr3", "BF3", "ZnCl2",
    "Cl[Al](Cl)Cl", "Cl[Fe](Cl)Cl", "Br[Fe](Br)Br", "Cl[Zn]Cl",
    "FB(F)F", "CC[O+](CC)[B-](F)(F)F", "ClB(Cl)Cl", "BrB(Br)Br", "IB(I)I",
}
PHOTOCHEM_ANY_LIGHT = {"hv:light", "hv:lamp", "hv:uv", "hv:uvc", "hv:blue", "hv:sun", "cat:hv", "cat:uv"}
PHOTOCHEM_UV_STRICT = {"hv:uv", "hv:uvc", "cat:uv", "cat:uv_strict"}
CARBENE_CATS = PHOTOCHEM_ANY_LIGHT | {"[Cu]", "CuCl", "Cl[Cu]", "CuBr", "Br[Cu]", "CuCN", "N#C[Cu]", "Pd(OAc)2"}
RADICAL_INITIATORS = PHOTOCHEM_ANY_LIGHT | {
    "CC(C)(C#N)N=NC(C)(C)C#N",
    "O=C(OOC(=O)c1ccccc1)c1ccccc1",
    "OO",
    "cat:radical",
}


def catalyst_satisfied(req, present, catalysts, has_water=False):
    if not req:
        return True
    if has_water and req in ("cat:lewis_fc", "AlCl3", "FeCl3", "FeBr3"):
        present = {x for x in present if x not in WATER_SENSITIVE_LEWIS_CATS}
        catalysts = {x for x in catalysts if x not in WATER_SENSITIVE_LEWIS_CATS}
    if req in catalysts or req in present:
        return True
    generic_acid_tag = ("H+" in catalysts or "acid:general" in catalysts or "acid:strong" in catalysts)
    if req in ("acid:general", "acid:strong", "H+"):
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in GENERAL_STRONG_ACIDS)
    if req in ("acid:fischer_esterification", "acid:esterification"):
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in FISCHER_ACIDS)
    if req == "acid:acylation":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in ACYLATION_ACIDS)
    if req == "acid:nitration":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in NITRATION_ACIDS)
    if req == "acid:dehydration":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in DEHYDRATION_ACIDS)
    if req == "acid:substitution":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in SUBSTITUTION_ACIDS)
    if req == "acid:hydration":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in HYDRATION_ACIDS)
    if req == "acid:hydrolysis":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in HYDROLYSIS_ACIDS)
    if req == "acid:thioacetal":
        if generic_acid_tag:
            return True
        return any(a in present or a in catalysts for a in GENERAL_STRONG_ACIDS) or any(c in present or c in catalysts for c in LEWIS_FC_CATS)
    if req == "base:strong":
        return any(b in present or b in catalysts for b in STRONG_BASES)
    if req == "base:non_nucleophilic":
        return any(b in present or b in catalysts for b in NON_NUCLEOPHILIC_BASES)
    if req == "base:mild":
        return any(b in present or b in catalysts for b in MILD_BASES)
    if req == "cat:pd_cross":
        return any(c in catalysts or c in present for c in PD_CROSS_CATS)
    if req in ("cat:pd", "cat:raney_ni", "Pd/C"):
        return any(c in catalysts or c in present for c in HYDROGENATION_CATS)
    if req in ("FeBr3", "FeCl3"):
        return any(c in catalysts or c in present for c in ("FeBr3", "FeCl3", "Cl[Fe](Cl)Cl", "Br[Fe](Br)Br"))
    if req == "AlCl3":
        return any(c in catalysts or c in present for c in ("AlCl3", "Cl[Al](Cl)Cl"))
    if req == "ZnCl2":
        return any(c in catalysts or c in present for c in ("ZnCl2", "Cl[Zn]Cl"))
    if req == "CuCl":
        return any(c in catalysts or c in present for c in ("CuCl", "Cl[Cu]"))
    if req == "CuBr":
        return any(c in catalysts or c in present for c in ("CuBr", "Br[Cu]"))
    if req == "CuCN":
        return any(c in catalysts or c in present for c in ("CuCN", "N#C[Cu]"))
    if req == "CuI":
        return any(c in catalysts or c in present for c in ("CuI", "I[Cu]"))
    if req in ("OsO4", "O=[Os](=O)(=O)=O", "[O]=[Os](=[O])(=[O])=[O]"):
        return any(c in catalysts or c in present for c in ("OsO4", "O=[Os](=O)(=O)=O", "[O]=[Os](=[O])(=[O])=[O]"))
    if req == "cat:lewis_fc":
        return any(c in catalysts or c in present for c in LEWIS_FC_CATS)
    if req in ("cat:hv", "cat:uv", "hv"):
        return any(c in catalysts or c in present for c in PHOTOCHEM_ANY_LIGHT)
    if req == "cat:uv_strict":
        return any(c in catalysts or c in present for c in PHOTOCHEM_UV_STRICT)
    if req == "cat:radical":
        return any(c in catalysts or c in present for c in RADICAL_INITIATORS)
    if req == "cat:carbene":
        return any(c in catalysts or c in present for c in CARBENE_CATS)
    return False


# ==================== 化合物物性与 2D 键线式生成 ====================
def _min_nonbonded_ratio(m2):
    n = m2.GetNumAtoms()
    nb = m2.GetNumBonds()
    if n < 3 or nb < 2:
        return 1.0
    conf = m2.GetConformer()
    pts = [(float(conf.GetAtomPosition(i).x), float(conf.GetAtomPosition(i).y)) for i in range(n)]
    blens = []
    bonded = set()
    for b in m2.GetBonds():
        u, v = b.GetBeginAtomIdx(), b.GetEndAtomIdx()
        bonded.add((min(u, v), max(u, v)))
        blens.append(((pts[u][0] - pts[v][0]) ** 2 + (pts[u][1] - pts[v][1]) ** 2) ** 0.5)
    avg_bl = sum(blens) / len(blens) if blens else 1.0
    if avg_bl < 1e-4:
        return 0.0
    min_d = 999.0
    for i in range(n):
        for j in range(i + 1, n):
            if (i, j) in bonded:
                continue
            d = ((pts[i][0] - pts[j][0]) ** 2 + (pts[i][1] - pts[j][1]) ** 2) ** 0.5 / avg_bl
            if d < min_d:
                min_d = d
    return min_d


def _has_bent_cumulene_center(m2):
    for a in m2.GetAtoms():
        if a.GetDegree() == 2 and a.GetSymbol() in ("S", "Se", "O", "P"):
            bds = list(a.GetBonds())
            if all(b.GetBondType() == Chem.BondType.DOUBLE for b in bds):
                return True
    return False


def _is_3d_cage_frag(mol):
    if mol is None or mol.GetNumAtoms() < 4:
        return False
    try:
        Chem.FastFindRings(mol)
    except Exception:
        return False
    if mol.GetRingInfo().NumRings() < 2:
        return False
    try:
        if rdMolDescriptors.CalcNumBridgeheadAtoms(mol) >= 2:
            return True
    except Exception:
        pass
    try:
        symm_rings = Chem.GetSymmSSSR(mol)
        n = mol.GetNumAtoms()
        atom_ring_sizes = [[] for _ in range(n)]
        for ring in symm_rings:
            rsz = len(ring)
            for aidx in ring:
                atom_ring_sizes[aidx].append(rsz)
        cage_atoms = sum(
            1 for i in range(n)
            if len(atom_ring_sizes[i]) >= 3
            and (not mol.GetAtomWithIdx(i).GetIsAromatic() or any(s <= 4 for s in atom_ring_sizes[i]))
        )
        return cage_atoms >= 3
    except Exception:
        return False


def _kamada_kawai_3d(frag, iters=180):
    n = frag.GetNumAtoms()
    # BFS 全点对最短路径距离
    adj = [[] for _ in range(n)]
    for b in frag.GetBonds():
        u, v = b.GetBeginAtomIdx(), b.GetEndAtomIdx()
        adj[u].append(v)
        adj[v].append(u)
    dist = [[999.0] * n for _ in range(n)]
    for s in range(n):
        dist[s][s] = 0.0
        q = [s]
        head = 0
        while head < len(q):
            u = q[head]
            head += 1
            du = dist[s][u] + 1.0
            for v in adj[u]:
                if dist[s][v] > du:
                    dist[s][v] = du
                    q.append(v)
    # 确定性 Fibonacci 球面初始坐标
    phi = (1.0 + math.sqrt(5.0)) * 0.5
    pts = []
    for i in range(n):
        zi = 1.0 - 2.0 * (i + 0.5) / max(1, n)
        ri = math.sqrt(max(0.0, 1.0 - zi * zi))
        th = 2.0 * math.pi * i / phi
        pts.append([ri * math.cos(th) * 1.6, ri * math.sin(th) * 1.6, zi * 1.6])
    # 弹簧松弛（步长逐渐退火）
    bonded = {(min(b.GetBeginAtomIdx(), b.GetEndAtomIdx()), max(b.GetBeginAtomIdx(), b.GetEndAtomIdx())) for b in frag.GetBonds()}
    for it in range(iters):
        lr = 0.08 * (1.0 - 0.7 * (it / max(1, iters)))
        fx = [0.0] * n
        fy = [0.0] * n
        fz = [0.0] * n
        for i in range(n):
            xi, yi, zi = pts[i]
            for j in range(i + 1, n):
                dij = dist[i][j]
                if dij >= 900.0:
                    continue
                target = 1.0 if (i, j) in bonded else (0.95 * dij if dij <= 2.0 else 0.78 * dij)
                w = 2.2 if (i, j) in bonded else (1.0 / (dij * dij))
                dx = pts[j][0] - xi
                dy = pts[j][1] - yi
                dz = pts[j][2] - zi
                d = math.sqrt(dx * dx + dy * dy + dz * dz)
                if d < 1e-4:
                    dx, dy, dz, d = 0.05 * ((i + 1) % 3 - 1), 0.05, 0.03, 0.08
                f = w * (d - target) / d
                dfx, dfy, dfz = f * dx, f * dy, f * dz
                fx[i] += dfx; fy[i] += dfy; fz[i] += dfz
                fx[j] -= dfx; fy[j] -= dfy; fz[j] -= dfz
        for i in range(n):
            mag = math.sqrt(fx[i] * fx[i] + fy[i] * fy[i] + fz[i] * fz[i])
            step = min(0.35, lr * mag)
            if mag > 1e-6:
                pts[i][0] += fx[i] / mag * step
                pts[i][1] += fy[i] / mag * step
                pts[i][2] += fz[i] / mag * step
    return [tuple(p) for p in pts]


def _embed_3d_coords(frag):
    n = frag.GetNumAtoms()
    try:
        work = Chem.Mol(frag)
        Chem.SanitizeMol(work)
        mh = Chem.AddHs(work)
    except Exception:
        return _kamada_kawai_3d(frag)

    for attempt in (0, 1):
        try:
            params = AllChem.ETKDGv3()
            params.randomSeed = 42
            if attempt == 1:
                params.useRandomCoords = True
                params.enforceChirality = False
                params.ignoreSmoothingFailures = True
                params.maxIterations = 500
            cid = AllChem.EmbedMolecule(mh, params)
            if cid >= 0:
                try:
                    if attempt == 0 and AllChem.MMFFHasAllMoleculeParams(mh):
                        AllChem.MMFFOptimizeMolecule(mh, maxIters=300)
                    else:
                        AllChem.UFFOptimizeMolecule(mh, maxIters=300)
                except Exception:
                    pass
                m3 = Chem.RemoveHs(mh)
                if m3.GetNumAtoms() == n and m3.GetNumConformers() > 0:
                    conf = m3.GetConformer()
                    return [
                        (float(conf.GetAtomPosition(i).x), float(conf.GetAtomPosition(i).y), float(conf.GetAtomPosition(i).z))
                        for i in range(n)
                    ]
        except Exception:
            continue
    return _kamada_kawai_3d(frag)


def _project_3d_best_2d(frag, pts3):
    n = len(pts3)
    bonds = [(b.GetBeginAtomIdx(), b.GetEndAtomIdx()) for b in frag.GetBonds()]
    bset = {(min(u, v), max(u, v)) for u, v in bonds}
    if not bonds:
        return [(p[0], p[1]) for p in pts3], [0.5] * n

    def _ccw(ax, ay, bx, by, cx, cy):
        return (cy - ay) * (bx - ax) > (by - ay) * (cx - ax)

    best_score = -1e9
    best_pts2 = None
    best_zs = None
    n_dirs = 144
    phi = (1.0 + math.sqrt(5.0)) * 0.5
    for k in range(n_dirs):
        vz = 1.0 - 2.0 * (k + 0.5) / n_dirs
        r_xy = math.sqrt(max(0.0, 1.0 - vz * vz))
        th = 2.0 * math.pi * k / phi
        vx, vy = r_xy * math.cos(th), r_xy * math.sin(th)
        up = (0.0, 0.0, 1.0) if abs(vz) < 0.9 else (1.0, 0.0, 0.0)
        ux = up[1] * vz - up[2] * vy
        uy = up[2] * vx - up[0] * vz
        uz = up[0] * vy - up[1] * vx
        ul = math.sqrt(ux * ux + uy * uy + uz * uz)
        ux /= ul; uy /= ul; uz /= ul
        wx = vy * uz - vz * uy
        wy = vz * ux - vx * uz
        wz = vx * uy - vy * ux

        pts2 = [(p[0] * ux + p[1] * uy + p[2] * uz, p[0] * wx + p[1] * wy + p[2] * wz) for p in pts3]
        zs = [p[0] * vx + p[1] * vy + p[2] * vz for p in pts3]

        blens = [math.hypot(pts2[u][0] - pts2[v][0], pts2[u][1] - pts2[v][1]) for u, v in bonds]
        avg_b = sum(blens) / len(blens)
        if avg_b < 1e-6:
            continue
        min_b = min(blens) / avg_b
        max_b = max(blens) / avg_b

        min_nb = 1.0
        has_nb = False
        for i in range(n):
            xi, yi = pts2[i]
            for j in range(i + 1, n):
                if (i, j) not in bset:
                    d = math.hypot(xi - pts2[j][0], yi - pts2[j][1]) / avg_b
                    if not has_nb or d < min_nb:
                        min_nb = d
                        has_nb = True

        min_ab = 1.0
        has_ab = False
        for i in range(n):
            px, py = pts2[i]
            for u, v in bonds:
                if i == u or i == v:
                    continue
                ax, ay = pts2[u]
                bx, by = pts2[v]
                dx, dy = bx - ax, by - ay
                l2 = dx * dx + dy * dy
                t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / l2)) if l2 > 1e-9 else 0.0
                d = math.hypot(px - (ax + t * dx), py - (ay + t * dy)) / avg_b
                if not has_ab or d < min_ab:
                    min_ab = d
                    has_ab = True

        cross = 0
        for i in range(len(bonds)):
            u1, v1 = bonds[i]
            ax, ay = pts2[u1]
            bx, by = pts2[v1]
            for j in range(i + 1, len(bonds)):
                u2, v2 = bonds[j]
                if u1 in (u2, v2) or v1 in (u2, v2):
                    continue
                cx_, cy_ = pts2[u2]
                dx_, dy_ = pts2[v2]
                if (_ccw(ax, ay, cx_, cy_, dx_, dy_) != _ccw(bx, by, cx_, cy_, dx_, dy_)
                        and _ccw(ax, ay, bx, by, cx_, cy_) != _ccw(ax, ay, bx, by, dx_, dy_)):
                    cross += 1

        score = (
            3.2 * min(min_ab, 0.48)
            + 2.4 * min(min_nb, 0.72)
            + 2.0 * min(min_b, 0.68)
            - 0.65 * max(0.0, max_b - 1.32)
            - 0.08 * cross
        )
        if score > best_score:
            best_score = score
            best_pts2 = pts2
            best_zs = zs

    if best_pts2 is None:
        return [(p[0], p[1]) for p in pts3], [0.5] * n

    # 主轴水平旋转（适配 Tooltip / 画板横向比例）
    mx = sum(p[0] for p in best_pts2) / n
    my = sum(p[1] for p in best_pts2) / n
    cxx = sum((p[0] - mx) ** 2 for p in best_pts2)
    cyy = sum((p[1] - my) ** 2 for p in best_pts2)
    cxy = sum((p[0] - mx) * (p[1] - my) for p in best_pts2)
    if abs(cxx - cyy) > 1e-6 or abs(cxy) > 1e-6:
        ang = 0.5 * math.atan2(2.0 * cxy, cxx - cyy)
        ca, sa = math.cos(-ang), math.sin(-ang)
        best_pts2 = [((p[0] - mx) * ca - (p[1] - my) * sa, (p[0] - mx) * sa + (p[1] - my) * ca) for p in best_pts2]
    # 归一化深度 z ∈ [0.0, 1.0]（1.0 靠近观察者，0.0 远离观察者）
    min_z, max_z = min(best_zs), max(best_zs)
    if max_z - min_z > 1e-4:
        norm_zs = [(zv - min_z) / (max_z - min_z) for zv in best_zs]
    else:
        norm_zs = [0.5] * n
    return best_pts2, norm_zs


def _layout_2d_frag(frag):
    m2 = Chem.Mol(frag)
    AllChem.Compute2DCoords(m2)
    if m2.GetNumAtoms() >= 6 and not _has_bent_cumulene_center(m2):
        try:
            ratio_def = _min_nonbonded_ratio(m2)
            if ratio_def < 0.25:
                from rdkit.Chem import rdCoordGen
                m_cg = Chem.Mol(frag)
                rdCoordGen.AddCoords(m_cg)
                if _min_nonbonded_ratio(m_cg) > max(0.5, ratio_def * 2.0):
                    m2 = m_cg
        except Exception:
            pass
    conf = m2.GetConformer()
    return [(float(conf.GetAtomPosition(i).x), float(conf.GetAtomPosition(i).y)) for i in range(m2.GetNumAtoms())]


def build_graph_2d(mol):
    if mol is None or mol.GetNumAtoms() == 0:
        return None
    n = mol.GetNumAtoms()
    raw_pts = [(0.0, 0.0)] * n
    raw_zs = [0.5] * n
    any_3d = False
    try:
        frag_idx_lists = Chem.GetMolFrags(mol, asMols=False)
        frag_mols = Chem.GetMolFrags(mol, asMols=True, sanitizeFrags=False)
    except Exception:
        return None

    # 单片段快速路径
    if len(frag_mols) == 1:
        f = frag_mols[0]
        try:
            if _is_3d_cage_frag(f):
                pts3 = _embed_3d_coords(f)
                pts2, zs2 = _project_3d_best_2d(f, pts3)
                any_3d = True
            else:
                pts2 = _layout_2d_frag(mol)
                zs2 = [0.5] * n
        except Exception:
            return None
        for i in range(n):
            raw_pts[i] = pts2[i]
            raw_zs[i] = zs2[i]
    else:
        offset_x = 0.0
        for idxs, f in zip(frag_idx_lists, frag_mols):
            fn = len(idxs)
            try:
                if _is_3d_cage_frag(f):
                    pts3 = _embed_3d_coords(f)
                    pts2, zs2 = _project_3d_best_2d(f, pts3)
                    any_3d = True
                elif fn == 1:
                    pts2 = [(0.0, 0.0)]
                    zs2 = [0.5]
                else:
                    pts2 = _layout_2d_frag(f)
                    zs2 = [0.5] * fn
            except Exception:
                return None
            # 统一每个多原子片段的平均键长为 1.0，使离子盐与主骨架尺度协调
            blens = [math.hypot(pts2[b.GetBeginAtomIdx()][0] - pts2[b.GetEndAtomIdx()][0],
                                pts2[b.GetBeginAtomIdx()][1] - pts2[b.GetEndAtomIdx()][1]) for b in f.GetBonds()]
            if blens:
                avg_b = sum(blens) / len(blens)
                if avg_b > 1e-4:
                    pts2 = [(p[0] / avg_b, p[1] / avg_b) for p in pts2]
            xs_f = [p[0] for p in pts2]
            ys_f = [p[1] for p in pts2]
            min_xf, max_xf = min(xs_f), max(xs_f)
            cy_f = (min(ys_f) + max(ys_f)) * 0.5
            for local_i, orig_i in enumerate(idxs):
                raw_pts[orig_i] = (pts2[local_i][0] - min_xf + offset_x, pts2[local_i][1] - cy_f)
                raw_zs[orig_i] = zs2[local_i]
            offset_x += max(0.4, max_xf - min_xf) + (1.1 if fn == 1 else 1.4)

    xs = [p[0] for p in raw_pts]
    ys = [p[1] for p in raw_pts]
    min_x, max_x = min(xs), max(xs)
    min_y, max_y = min(ys), max(ys)
    span = max(max_x - min_x, max_y - min_y, 1e-4)
    cx = (min_x + max_x) * 0.5
    cy = (min_y + max_y) * 0.5
    atoms = []
    for i in range(n):
        a = mol.GetAtomWithIdx(i)
        nx = 0.5 + (raw_pts[i][0] - cx) / span * 0.8 if span > 1e-3 else 0.5
        ny = 0.5 - (raw_pts[i][1] - cy) / span * 0.8 if span > 1e-3 else 0.5
        atoms.append([
            a.GetSymbol(),
            round(nx, 3),
            round(ny, 3),
            int(a.GetFormalCharge()),
            int(a.GetTotalNumHs()),
        ])
    bonds = []
    for b in mol.GetBonds():
        bt = b.GetBondType()
        if b.GetIsAromatic() or bt == Chem.BondType.AROMATIC:
            order = 4
        elif bt == Chem.BondType.DOUBLE:
            order = 2
        elif bt == Chem.BondType.TRIPLE:
            order = 3
        else:
            order = 1
        bonds.append([b.GetBeginAtomIdx(), b.GetEndAtomIdx(), order])
    payload = {"a": atoms, "b": bonds}
    if any_3d and (max(raw_zs) - min(raw_zs) > 0.05):
        payload["z"] = [round(zv, 3) for zv in raw_zs]
    return json.dumps(payload, separators=(",", ":"))


_DB_NAME_MAP = None
_DB_FLAT_NAME_MAP = None

_RAW_EXACT_ZH_NAMES = {
    # 常见脂肪族 / 卤代 / 脂环酰氯
    "CC(=O)Cl": "乙酰氯",
    "CCC(=O)Cl": "丙酰氯",
    "CCCC(=O)Cl": "丁酰氯",
    "CC(C)C(=O)Cl": "异丁酰氯",
    "CCCCC(=O)Cl": "戊酰氯",
    "CC(C)CC(=O)Cl": "异戊酰氯",
    "CC(C)(C)C(=O)Cl": "新戊酰氯",
    "CCCCCC(=O)Cl": "己酰氯",
    "CCCCCCC(=O)Cl": "庚酰氯",
    "CCCCCCCC(=O)Cl": "辛酰氯",
    "ClCC(=O)Cl": "氯乙酰氯",
    "ClC(Cl)C(=O)Cl": "二氯乙酰氯",
    "ClC(Cl)(Cl)C(=O)Cl": "三氯乙酰氯",
    "FC(F)(F)C(=O)Cl": "三氟乙酰氯",
    "BrCC(=O)Cl": "溴乙酰氯",
    "C=CC(=O)Cl": "丙烯酰氯",
    "C=C(C)C(=O)Cl": "甲基丙烯酰氯",
    "O=C(Cl)C(=O)Cl": "草酰氯 ((COCl)2)",
    "O=C(Cl)CC(=O)Cl": "丙二酰氯",
    "O=C(Cl)CCC(=O)Cl": "丁二酰氯",
    "O=C(Cl)CCCC(=O)Cl": "戊二酰氯",
    "O=C(Cl)CCCCC(=O)Cl": "己二酰氯",
    "O=C(Cl)C1CC1": "环丙烷甲酰氯",
    "O=C(Cl)C1CCC1": "环丁烷甲酰氯",
    "O=C(Cl)C1CCCC1": "环戊烷甲酰氯",
    "O=C(Cl)C1CCCCC1": "环己烷甲酰氯",
    # 常见芳香族 / 芳烷基 / 杂环酰氯
    "O=C(Cl)c1ccccc1": "苯甲酰氯",
    "O=C(Cl)Cc1ccccc1": "苯乙酰氯",
    "O=C(Cl)CCc1ccccc1": "3-苯丙酰氯",
    "O=C(Cl)C=Cc1ccccc1": "肉桂酰氯",
    "O=C(Cl)c1ccccc1O": "水杨酰氯",
    "COc1ccc(C(=O)Cl)cc1": "4-甲氧基苯甲酰氯",
    "COc1cccc(C(=O)Cl)c1": "3-甲氧基苯甲酰氯",
    "COc1ccccc1C(=O)Cl": "2-甲氧基苯甲酰氯",
    "Cc1ccc(C(=O)Cl)cc1": "4-甲基苯甲酰氯",
    "O=C(Cl)c1ccc([N+](=O)[O-])cc1": "4-硝基苯甲酰氯",
    "O=C(Cl)c1cccc([N+](=O)[O-])c1": "3-硝基苯甲酰氯",
    "O=C(Cl)c1ccc(Cl)cc1": "4-氯苯甲酰氯",
    "O=C(Cl)c1ccc(Br)cc1": "4-溴苯甲酰氯",
    "O=C(Cl)c1ccc(F)cc1": "4-氟苯甲酰氯",
    "O=C(Cl)c1cc([N+](=O)[O-])cc([N+](=O)[O-])c1": "3,5-二硝基苯甲酰氯",
    "O=C(Cl)c1cc(Cl)cc(Cl)c1": "3,5-二氯苯甲酰氯",
    "O=C(Cl)c1cccnc1": "烟酰氯",
    "O=C(Cl)c1ccncc1": "异烟酰氯",
    "O=C(Cl)c1ccco1": "2-呋喃甲酰氯",
    "O=C(Cl)c1cccs1": "2-噻吩甲酰氯",
    "O=C(Cl)c1ccc2ccccc2c1": "2-萘甲酰氯",
    "O=C(Cl)c1cccc2ccccc12": "1-萘甲酰氯",
    # 常见酸酐 / 高频中间体
    "CCC(=O)OC(=O)CC": "丙酸酐",
    "CCCC(=O)OC(=O)CCC": "丁酸酐",
    "O=C(OC(=O)c1ccccc1)c1ccccc1": "苯甲酸酐",
    "O=C1OC(=O)c2ccccc12": "邻苯二甲酸酐",
    "C=C=C": "丙二烯 (Allene)",
    "C=C=Cc1ccccc1": "苯基丙二烯",
    "CC(=O)NCc1ccccc1": "N-苄基乙酰胺",
    "COc1ccc(C=CC(=O)c2ccccc2)cc1": "4-甲氧基查耳酮",
    "COc1ccc(/C=C/C(=O)c2ccccc2)cc1": "4-甲氧基查耳酮",
    "CCCc1ccccc1": "正丙基苯",
    "c1ccc(COc2ccccc2)cc1": "苄基苯基醚",
    "COc1ccc(-c2ccccc2)cc1": "4-甲氧基联苯",
    "CC(=O)Nc1ccc(O)cc1": "对乙酰氨基酚",
    "CC(=O)Oc1ccccc1C(=O)O": "阿司匹林",
    "CCOC(=O)c1ccccc1": "苯甲酸乙酯",
    "ClC1(Cl)CC1": "1,1-二氯环丙烷",
    "BrC1(Br)CC1": "1,1-二溴环丙烷",
    "ClC1(Cl)CC1c1ccccc1": "1,1-二氯-2-苯基环丙烷",
    "NCc1ccccc1": "苄胺",
    "N#Cc1ccccc1": "苯甲腈",
    "O=C(O)Cc1ccccc1": "苯乙酸",
    "O=C(O)CCc1ccccc1": "3-苯丙酸",
    "O=C(O)C=Cc1ccccc1": "肉桂酸",
    "O=CC=Cc1ccccc1": "肉桂醛",
    "COc1ccc(C(=O)O)cc1": "4-甲氧基苯甲酸",
    "COc1ccc(C#N)cc1": "4-甲氧基苯腈",
    "COc1ccc(C=O)cc1": "4-甲氧基苯甲醛",
    "COc1ccc(Br)cc1": "4-溴苯甲醚",
    "COc1ccc(N)cc1": "4-甲氧基苯胺",
    "COc1ccc(O)cc1": "4-甲氧基苯酚",
    "COc1ccc(OC)cc1": "1,4-二甲氧基苯",
    "O=C(O)c1ccc([N+](=O)[O-])cc1": "4-硝基苯甲酸",
    "O=C(O)c1ccc(Cl)cc1": "4-氯苯甲酸",
    "O=C(O)c1ccc(Br)cc1": "4-溴苯甲酸",
    "Cc1ccc(C(=O)O)cc1": "4-甲基苯甲酸",
    "O=C(O)C1CCCCC1": "环己烷甲酸",
    "O=C(O)C1CCCC1": "环戊烷甲酸",
    "O=C(O)C1CC1": "环丙烷甲酸",
    "O=C(O)c1cccnc1": "烟酸",
    "O=C(O)c1ccncc1": "异烟酸",
    "O=C(O)c1ccco1": "2-糠酸",
    "O=C(O)c1cccs1": "2-噻吩甲酸",
    "CCC(=O)c1ccccc1": "苯丙酮",
    "CCCC(=O)c1ccccc1": "苯丁酮",
    "O=C(c1ccccc1)c1ccccc1": "二苯甲酮",
    "CC(=O)C(=O)c1ccccc1": "1-苯基-1,2-丙二酮",
    "ClCC(=O)c1ccccc1": "2-氯苯乙酮",
    "BrCC(=O)c1ccccc1": "2-溴苯乙酮",
    "O=[N+]([O-])c1ccc(N)cc1": "4-硝基苯胺",
    "O=[N+]([O-])c1ccc(O)cc1": "4-硝基苯酚",
    "O=[N+]([O-])c1ccc(OC)cc1": "4-硝基苯甲醚",
    "CCCC(=O)O": "丁酸",
    "CC(C)C(=O)O": "异丁酸",
    "CC(C)(C)C(=O)O": "新戊酸",
    "CCCCC(=O)O": "戊酸",
    "CCCCCC(=O)O": "己酸",
    "CCC(=O)O": "丙酸",
    "CC(=O)O": "乙酸",
    "O=CO": "甲酸",
    "C12C3C4C1C5C2C3C45": "立方烷",
    "O=C(O)C12C3C4C5C3C1C5(C(=O)O)C42": "1,4-立方烷二甲酸",
    "O=C([O-])C12C3C4C5C3C1C5(C(=O)[O-])C42.[Na+].[Na+]": "1,4-立方烷二甲酸二钠",
    "O=C1C2C3C4C(=O)C5(Br)C3C1(Br)C5C24": "1,4-二溴双高立方烷二酮",
    "O=C1C(Br)=CC2C3C=C(Br)C(=O)C3C12": "2,4-二溴二环戊二烯二酮",
    "BrC1=CC2C3C=C(Br)C4(OCCO4)C3C1C21OCCO1": "2-溴环戊二烯酮缩酮 Diels-Alder 二聚体",
    "BrC1CCC(Br)(Br)C12OCCO2": "2,2,5-三溴环戊酮乙二醇缩酮",
    "C1CCC2(C1)OCCO2": "环戊酮乙二醇缩酮",
    "O=C1CCCC1": "环戊酮",
    "C1C2CC3CC1CC(C2)C3": "金刚烷",
    "C1CC2C3CCC(C3)C2C1": "四氢双环戊二烯",
    "C1=CC2C3C=CC(C3)C2C1": "双环戊二烯",
    "c1ccc2cc3ccccc3cc2c1": "蒽",
    "c1ccc2c(c1)Cc1ccccc1C2": "9,10-二氢蒽",
    "c1ccc2c(c1)ccc1ccccc12": "菲",
    "c1ccc2c(c1)CCc1ccccc1-2": "9,10-二氢菲",
    "c1ccc(C=Cc2ccccc2)cc1": "二苯乙烯",
    "c1ccc2c(c1)Cc1ccccc1-2": "芴",
    "O=C1c2ccccc2-c2ccccc21": "9-芴酮",
    "O=C(O)c1ccccc1-c1ccccc1": "邻苯基苯甲酸",
    "O=C(Cl)c1ccccc1-c1ccccc1": "邻苯基苯甲酰氯",
    "c1ccc2c(c1)[nH]c1ccccc12": "咔唑",
    "c1ccc2c3c([nH]c2c1)CCCC3": "1,2,3,4-四氢咔唑",
    "c1ccc2c(c1)CCCC2": "四氢萘",
    "c1nnn[nH]1": "1H-四唑",
    "C1N=NN=N1": "5H-四唑",
    "c1ccc(-c2nnn[nH]2)cc1": "5-苯基-1H-四唑",
    "c1cn[nH]n1": "1H-1,2,3-三唑",
    "c1c[nH]cn1": "咪唑",
    "c1cn[nH]c1": "吡唑",
    "c1cncnc1": "嘧啶",
    "O=C1CC(=O)NC(=O)N1": "巴比妥酸",
    "CCC1(c2ccccc2)C(=O)NC(=O)NC1=O": "苯巴比妥",
    "O=C1NS(=O)(=O)c2ccccc21": "糖精",
    "Cc1ccccc1S(N)(=O)=O": "邻甲苯磺酰胺",
    "Cc1ccccc1S(=O)(=O)Cl": "邻甲苯磺酰氯",
    "O=c1cc(-c2ccccc2)oc2ccccc12": "黄酮",
    "O=C(/C=C/c1ccccc1)c1ccccc1O": "2'-羟基查尔酮",
    "CC(=O)c1ccccc1O": "2-羟基苯乙酮",
    "c1ccc(Oc2ccccc2)cc1": "二苯醚",
    "C1CCC1": "环丁烷",
    "C1=CC=CC=CC=C1": "环辛四烯",
    "O=C(O)CCl": "氯乙酸",
    "O=C(Cl)CCl": "氯乙酰氯",
    "CCNCC": "二乙胺",
    "Cc1cccc(C)c1": "间二甲苯",
    "Cc1cccc(C)c1N": "2,6-二甲基苯胺",
    "CC(C)Cc1ccc(C(C)C(=O)O)cc1": "布洛芬",
    "CCN(CC)CC(=O)Nc1c(C)cccc1C": "利多卡因",
    "CCOC(=O)c1ccc(N)cc1": "苯佐卡因",
    "O=C(O)c1ccc(O)cc1": "4-羟基苯甲酸",
    "O=C(O)c1cccc(Br)c1": "3-溴苯甲酸",
    "c1ccc(Cc2ccccc2)cc1": "二苯甲烷",
    "CCC(c1ccccc1)(C(=O)OCC)C(=O)OCC": "2-乙基-2-苯基丙二酸二乙酯",
    "CC(=O)Cl": "乙酰氯",
    "CCC(=O)Cl": "丙酰氯",
    "CCCC(=O)Cl": "丁酰氯",
    "CCCCC(=O)O": "戊酸",
    "CCCCCC(=O)O": "己酸",
    "CCCCC(=O)OC(=O)CCCC": "戊酸酐",
    "CCCCCC(=O)OC(=O)CCCCC": "己酸酐",
    "CCCC(=O)OC(=O)CCC": "丁酸酐",
    "O=C(O)CCCC(=O)O": "戊二酸",
    "O=C1CCCC(=O)O1": "戊二酸酐",
    "O=C(O)/C=C\\C(=O)O": "顺丁烯二酸",
    "O=C(O)/C=C/C(=O)O": "反丁烯二酸",
    "O=C(O)CCCCCC(=O)O": "庚二酸",
    "CC(C(=O)O)C(=O)O": "甲基丙二酸",
    "O=C(O)C(C(=O)O)c1ccccc1": "苯基丙二酸",
    "O=C(O)CCC(=O)c1ccccc1": "4-氧代-4-苯基丁酸",
    "O=C(O)CCCc1ccccc1": "4-苯基丁酸",
    "O=C(Cl)CCCc1ccccc1": "4-苯基丁酰氯",
    "O=C1CCCc2ccccc21": "1-四氢萘酮",
    "OC1CCCc2ccccc21": "1-四氢萘醇",
    "C1=Cc2ccccc2CC1": "1,2-二氢萘",
    "O=C(O)c1ccccc1C(=O)c1ccccc1": "2-苯甲酰基苯甲酸",
    "O=C(O)c1ccccc1C(=O)c1ccc(C)cc1": "2-(4-甲基苯甲酰基)苯甲酸",
    "Cc1ccc2c(c1)C(=O)c1ccccc1C2=O": "2-甲基蒽醌",
    "Cc1ccc2cc3ccccc3cc2c1": "2-甲基蒽",
    "O=C(O)CCC(=O)c1ccc(OC)cc1": "4-(4-甲氧基苯基)-4-氧代丁酸",
    "O=C(O)CCCc1ccc(OC)cc1": "4-(4-甲氧基苯基)丁酸",
    "O=C(Cl)CCCc1ccc(OC)cc1": "4-(4-甲氧基苯基)丁酰氯",
    "COc1ccc2c(c1)C(=O)CCC2": "6-甲氧基-1-四氢萘酮",
    "ON=C1CCCCC1": "环己酮肟",
    "O=C1CCCCCN1": "ε-己内酰胺",
    "O=C1CCCCCO1": "ε-己内酯",
    "ON=C1CCCC1": "环戊酮肟",
    "O=C1CCCCN1": "δ-戊内酰胺",
    "O=C1CCCCO1": "δ-戊内酯",
    "O=C1CCCCC1Cl": "2-氯环己酮",
    "O=C1CCCCC1Br": "2-溴环己酮",
    "O=C(O)C1CCCC1": "环戊烷甲酸",
    "O=C([O-])C1CCCC1.[Na+]": "环戊烷甲酸钠",
    "O=C(c1ccccc1)C(O)c1ccccc1": "苯偶姻",
    "O=C(C(=O)c1ccccc1)c1ccccc1": "苯偶酰",
    "O=C(O)C(O)(c1ccccc1)c1ccccc1": "二苯羟乙酸",
    "O=C([O-])C(O)(c1ccccc1)c1ccccc1.[Na+]": "二苯羟乙酸钠",
    "C=CCOc1ccccc1": "烯丙基苯基醚",
    "C=CCc1ccccc1O": "2-烯丙基苯酚",
    "O=C(N=[N+]=[N-])c1ccccc1": "苯甲酰叠氮",
    "O=C=Nc1ccccc1": "异氰酸苯酯",
    "C=[N+]=[N-]": "重氮甲烷",
    "[N-]=[N+]=CC(=O)c1ccccc1": "α-重氮苯乙酮",
    "c1ccc(N=Nc2ccccc2)cc1": "偶氮苯",
    "c1ccc(NNc2ccccc2)cc1": "1,2-二苯肼",
    "Nc1ccc(-c2ccc(N)cc2)cc1": "联苯胺",
    "Cc1ccc(C)o1": "2,5-二甲基呋喃",
    "Cc1ccc(C)[nH]1": "2,5-二甲基吡咯",
    "Cc1ccc(C)s1": "2,5-二甲基噻吩",
    "Cc1cc(=O)oc2ccccc12": "4-甲基香豆素",
    "Cc1cc(=O)oc2cc(O)ccc12": "7-羟基-4-甲基香豆素",
    "CC(=O)NCCc1ccccc1": "N-苯乙基乙酰胺",
    "CC1=NCCc2ccccc21": "1-甲基-3,4-二氢异喹啉",
    "Cc1nccc2ccccc12": "1-甲基异喹啉",
    "NCC1(O)CCCC1": "1-(氨甲基)环戊醇",
    "N#CC1(O)CCCC1": "1-羟基环戊烷甲腈",
    "O=C1CCCCC12CCCC2": "螺[4.5]癸-6-酮",
    "OC1(C2(O)CCCC2)CCCC1": "1,1'-双环戊基-1,1'-二醇",
    "CC1(C)C=CC(=O)C=C1": "4,4-二甲基环己-2,5-二烯酮",
    "Cc1ccc(O)cc1C": "3,4-二甲基苯酚",
    "Cc1[nH]c2ccccc2c1C": "2,3-二甲基吲哚",
    "Cc1[nH]c2ccccc2c1": "2-甲基吲哚",
    "CC(C)=NNc1ccccc1": "丙酮苯腙",
    "CCC(C)=NNc1ccccc1": "丁酮苯腙",
    "Cc1ccc2ncccc2c1": "6-甲基喹啉",
    "CCOC(=O)C1=C(C)NC(=O)NC1c1ccccc1": "6-甲基-2-氧代-4-苯基-1,2,3,4-四氢嘧啶-5-甲酸乙酯",
    "CCOC(=O)C1CCCC1=O": "2-氧代环戊烷甲酸乙酯",
    "O=C1CCC=C1": "2-环戊烯酮",
    "O=C1CCCC=C1": "2-环己烯酮",
    "CC1=CC(=O)CC1": "3-甲基-2-环戊烯酮",
    "CC1=CC(=O)CCC1": "3-甲基-2-环己烯酮",
    "O=C1CCCC1O": "2-羟基环戊酮",
    "O=C1CCCCC1O": "2-羟基环己酮",
    "CCOC(=O)CCCC(=O)OCC": "戊二酸二乙酯",
    "O=C(O)CCc1ccccc1": "3-苯基丙酸",
    "O=C(Cl)CCc1ccccc1": "3-苯基丙酰氯",
    "O=C1CCc2ccccc21": "1-茚满酮",
    "NCCc1ccccc1": "2-苯乙胺",
    "CC1NCCc2ccccc21": "1-甲基-1,2,3,4-四氢异喹啉",
    "C=CC=O": "丙烯醛",
    "CC(=O)CCCC(C)=O": "2,6-庚二酮",
    "O=C1C=CC(=O)c2ccccc21": "1,4-萘醌",
    "Clc1cccnc1": "3-氯吡啶",
    "Oc1cccc(O)c1": "间苯二酚",
    "Oc1ccccc1O": "邻苯二酚",
    "Oc1ccc(O)cc1": "对苯二酚",
    "COc1ccccc1O": "愈创木酚",
    "COc1ccc(O)cc1": "4-甲氧基苯酚",
    "COc1cc(C=O)ccc1O": "香兰素",
    "Oc1ccc2ccccc2c1": "2-萘酚",
    "Oc1cccc2ccccc12": "1-萘酚",
    "O=C1C=CC(=O)C=C1": "对苯醌",
    "Oc1ccccc1Cl": "邻氯苯酚",
    "Nc1ccccc1O": "邻氨基苯酚",
    "OC(c1ccccc1)(c1ccccc1)c1ccccc1": "三苯甲醇",
    "c1ccc2cnccc2c1": "异喹啉",
    "O=C(O)c1ccccn1": "吡啶-2-甲酸",
    "O=C1NC(=O)c2ccccc21": "邻苯二甲酰亚胺",
    "NNc1ccccc1": "苯肼",
    "N#[N+]c1ccccc1O.[Cl-]": "2-羟基重氮苯氯化物",
    "O=CNCCc1ccccc1": "N-甲酰基-2-苯乙胺",
    "C1=NCCc2ccccc21": "3,4-二氢异喹啉",
    "Cc1ccccn1": "2-甲基吡啶",
    "CC(=O)C(=O)C": "丁二酮",
    "COC(=O)OC": "碳酸二甲酯 (DMC)",
    "CCOC(=O)OCC": "碳酸二乙酯 (DEC)",
    "COC(=O)OCC": "碳酸甲乙酯 (EMC)",
    "O=C(Oc1ccccc1)Oc1ccccc1": "碳酸二苯酯 (DPC)",
    "COC(=O)Oc1ccccc1": "碳酸甲基苯酯",
    "CCOC(=O)Oc1ccccc1": "碳酸乙基苯酯",
    "O=c1oc2ccccc2o1": "邻苯二酚碳酸酯 (苯并[1,3]二氧杂环戊烯-2-酮)",
    "O=C1OCCO1": "碳酸乙烯酯 (EC)",
    "CC1COC(=O)O1": "碳酸丙烯酯 (PC)",
    "O=C1OCCCO1": "三亚甲基碳酸酯 (1,3-二氧六环-2-酮)",
    "CC(C)OC(=O)OC(C)C": "碳酸二异丙酯",
    "CCCCOC(=O)OCCCC": "碳酸二丁酯",
    "O=C(OCc1ccccc1)OCc1ccccc1": "碳酸二苄酯",
    "COC(=O)OCc1ccccc1": "碳酸甲基苄酯",
    "c1ccc2c(c1)OCO2": "1,3-苯并二氧杂环戊烯 (胡椒环)",
    "c1ccc2c(c1)OCCO2": "1,4-苯并二氧六环",
    "c1ccc(-c2ccccc2-c2ccccc2)cc1": "邻三联苯",
    "c1ccc(-c2cccc(-c3ccccc3)c2)cc1": "间三联苯",
    "c1ccc(-c2ccc(-c3ccccc3)cc2)cc1": "对三联苯",
    "Brc1ccccc1-c1ccccc1": "2-溴联苯",
    "Brc1cccc(-c2ccccc2)c1": "3-溴联苯",
    "Brc1ccc(-c2ccccc2)cc1": "4-溴联苯",
    "Clc1ccccc1-c1ccccc1": "2-氯联苯",
    "Clc1ccc(-c2ccccc2)cc1": "4-氯联苯",
    "Ic1ccccc1-c1ccccc1": "2-碘联苯",
    "Ic1ccc(-c2ccccc2)cc1": "4-碘联苯",
    "Oc1ccccc1-c1ccccc1": "2-苯基苯酚",
    "Oc1ccc(-c2ccccc2)cc1": "4-苯基苯酚",
    "Nc1ccccc1-c1ccccc1": "2-氨基联苯",
    "Nc1ccc(-c2ccccc2)cc1": "4-氨基联苯",
    "Cc1ccc(-c2ccccc2)cc1": "4-甲基联苯",
    "c1nn[nH]n1": "1H-四唑",
    "Nc1nn[nH]n1": "5-氨基-1H-四唑",
    "O=[N+]([O-])c1nn[nH]n1": "5-硝基-1H-四唑",
    "Cc1nn[nH]n1": "5-甲基-1H-四唑",
    "c1nc[nH]n1": "1,2,4-三唑",
    "c1cn[nH]n1": "1,2,3-三唑",
    "c1ncncn1": "1,3,5-三嗪",
    "Oc1ccccc1OCCl": "2-(氯甲氧基)苯酚",
    "Oc1ccccc1OCBr": "2-(溴甲氧基)苯酚",
    "Oc1ccccc1OCCCl": "2-(2-氯乙氧基)苯酚",
    "Oc1ccccc1OCCBr": "2-(2-溴乙氧基)苯酚",
}

EXACT_ZH_NAMES = {}
for _k, _v in _RAW_EXACT_ZH_NAMES.items():
    _m = Chem.MolFromSmiles(_k)
    if _m is not None:
        EXACT_ZH_NAMES[Chem.MolToSmiles(_m, canonical=True)] = _v
        EXACT_ZH_NAMES[Chem.MolToSmiles(_m, canonical=True, isomericSmiles=False)] = _v

_CN_NUM = {1: "", 2: "二", 3: "三", 4: "四", 5: "五", 6: "六"}
_ALKYL_CN = {
    1: "甲", 2: "乙", 3: "丙", 4: "丁", 5: "戊", 6: "己",
    7: "庚", 8: "辛", 9: "壬", 10: "癸", 11: "十一", 12: "十二",
}

_SUBST_MAP_EXACT = {
    "C": "甲基", "CC": "乙基", "CCC": "丙基", "CCCC": "丁基",
    "C(C)C": "异丙基", "CC(C)C": "异丁基", "C(C)CC": "仲丁基", "C(C)(C)C": "叔丁基",
    "CC(C)(C)C": "新戊基", "C=C": "乙烯基", "CC=C": "烯丙基", "C#C": "乙炔基",
    "OC": "甲氧基", "OCC": "乙氧基", "OCCC": "丙氧基", "OC(C)C": "异丙氧基",
    "Oc1ccccc1": "苯氧基", "OCc1ccccc1": "苄氧基", "O": "羟基",
    "N": "氨基", "NC": "甲氨基", "N(C)C": "二甲氨基", "NCC": "乙氨基", "N(CC)CC": "二乙氨基",
    "NC(=O)C": "乙酰氨基", "NC(=O)OC(C)(C)C": "Boc-氨基", "Nc1ccccc1": "苯氨基",
    "[N+](=O)[O-]": "硝基", "N=[N+]=[N-]": "叠氮基", "C#N": "氰基",
    "C=O": "甲酰基", "C(=O)C": "乙酰基", "C(=O)CC": "丙酰基", "C(=O)c1ccccc1": "苯甲酰基",
    "C(=O)O": "羧基", "C(=O)OC": "甲氧羰基", "C(=O)OCC": "乙氧羰基",
    "C(=O)N": "氨基甲酰基", "C(=O)Cl": "氯甲酰基",
    "F": "氟", "Cl": "氯", "Br": "溴", "I": "碘",
    "C(F)(F)F": "三氟甲基", "C(Cl)(Cl)Cl": "三氯甲基", "CCl": "氯甲基", "CBr": "溴甲基",
    "CO": "羟甲基", "CCO": "羟乙基", "CC(=O)O": "羧甲基", "CC(=O)Cl": "氯乙酰基",
    "S": "巯基", "SC": "甲硫基", "S(=O)(=O)O": "磺酸基", "S(=O)(=O)C": "甲磺酰基",
    "S(=O)(=O)N": "氨磺酰基", "c1ccccc1": "苯基", "Cc1ccccc1": "苄基",
    "CCc1ccccc1": "苯乙基", "C1CCCCC1": "环己基", "C1CCCC1": "环戊基", "C1CC1": "环丙基",
    "O[Si](C)(C)C(C)(C)C": "TBS-氧基", "O[Si](C)(C)C": "TMS-氧基",
    "OC(=O)C": "乙酰氧基", "OC(=O)c1ccccc1": "苯甲酰氧基",
    "B(O)O": "硼酸基",
}
_SUBST_BY_CAN = {}
for _sk, _sv in _SUBST_MAP_EXACT.items():
    _sm = Chem.MolFromSmiles(_sk)
    if _sm is not None:
        # 严格保留连接点原子 rootedAtAtom=0，区分 OC(甲氧基) vs CO(羟甲基)、OCC(乙氧基) vs CCO(羟乙基) 等
        _rooted = Chem.MolToSmiles(_sm, canonical=True, rootedAtAtom=0, isomericSmiles=False)
        _SUBST_BY_CAN[_rooted] = _sv

# 取代苯环母体优先序（数值越小越优先做母体）
_BENZ_PARENTS = [
    (1, "C(=O)O", "苯甲酸", None),
    (2, "S(=O)(=O)O", "苯磺酸", None),
    (3, "C(=O)Cl", "苯甲酰氯", None),
    (4, "C(=O)Br", "苯甲酰溴", None),
    (5, "C(=O)OC", "苯甲酸甲酯", None),
    (6, "C(=O)OCC", "苯甲酸乙酯", None),
    (7, "C(=O)OCCC", "苯甲酸丙酯", None),
    (8, "C(=O)OC(C)C", "苯甲酸异丙酯", None),
    (9, "C(=O)N", "苯甲酰胺", None),
    (10, "C#N", "苯甲腈", None),
    (11, "C=O", "苯甲醛", None),
    (12, "C(=O)C", "苯乙酮", None),
    (13, "C(=O)CC", "苯丙酮", None),
    (14, "C(=O)CCC", "苯丁酮", None),
    (15, "O", "苯酚", None),
    (16, "N", "苯胺", None),
    (17, "NC(=O)C", "乙酰苯胺", None),
    (18, "C(=O)Cc1ccccc1", "2-苯基苯乙酮", None),
    (19, "CC(=O)O", "苯乙酸", None),
    (20, "CC(=O)Cl", "苯乙酰氯", None),
    (21, "CC#N", "苯乙腈", None),
    (22, "CO", "苯甲醇", None),
    (23, "CN", "苄胺", None),
    (24, "CBr", "苄溴", None),
    (25, "CCl", "苄氯", None),
    (26, "OC", "苯甲醚", None),
    (27, "OCC", "苯乙醚", None),
    (28, "C=C", "苯乙烯", None),
    (29, "C#C", "苯乙炔", None),
    (30, "B(O)O", "苯基硼酸", None),
    (31, "[Mg]Br", "苯基溴化镁", None),
    (32, "[Mg]Cl", "苯基氯化镁", None),
    (33, "[Li]", "苯基锂", None),
    (34, "N=C=O", "异氰酸苯酯", None),
    (35, "N=[N+]=[N-]", "叠氮苯", None),
    (36, "c1ccccc1", "联苯", None),
    (37, "C", "甲苯", None),
]
_BENZ_PARENT_BY_CAN = {}
for _prio, _bs, _bname, _ in _BENZ_PARENTS:
    _bm = Chem.MolFromSmiles(_bs)
    if _bm is not None:
        _rooted = Chem.MolToSmiles(_bm, canonical=True, rootedAtAtom=0, isomericSmiles=False)
        _BENZ_PARENT_BY_CAN[_rooted] = (_prio, _bname)


def _load_db_name_map():
    """惰性只读加载同目录 reactions.db 的权威中文名映射（跳过旧版 '合成...' 泛称）"""
    global _DB_NAME_MAP, _DB_FLAT_NAME_MAP
    if _DB_NAME_MAP is not None:
        return _DB_NAME_MAP, _DB_FLAT_NAME_MAP
    exact_map = {}
    flat_map = {}
    try:
        db_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "reactions.db")
        if os.path.isfile(db_path):
            uri = f"file:{db_path}?mode=ro"
            conn = sqlite3.connect(uri, uri=True, timeout=2.0)
            try:
                for smi, name_zh in conn.execute("SELECT smiles, name_zh FROM compounds").fetchall():
                    if not name_zh or name_zh.startswith("合成"):
                        continue
                    m = Chem.MolFromSmiles(smi)
                    if m is None:
                        continue
                    c1 = Chem.MolToSmiles(m, canonical=True)
                    c2 = Chem.MolToSmiles(m, canonical=True, isomericSmiles=False)
                    exact_map.setdefault(c1, name_zh)
                    flat_map.setdefault(c2, name_zh)
            finally:
                conn.close()
    except Exception:
        pass
    _DB_NAME_MAP = exact_map
    _DB_FLAT_NAME_MAP = flat_map
    return _DB_NAME_MAP, _DB_FLAT_NAME_MAP


def _extract_group_smiles(mol, root_idx, exclude_set):
    """提取从 root_idx 出发、不进入 exclude_set 的取代基规范 SMILES"""
    stack = [root_idx]
    visited = set()
    while stack:
        cur = stack.pop()
        if cur in visited or cur in exclude_set:
            continue
        visited.add(cur)
        for nb in mol.GetAtomWithIdx(cur).GetNeighbors():
            ni = nb.GetIdx()
            if ni not in visited and ni not in exclude_set:
                stack.append(ni)
    if not visited:
        return None
    # 检查是否有其他边连回 exclude_set（排除并环/桥环）
    attach_edges = 0
    for idx in visited:
        for nb in mol.GetAtomWithIdx(idx).GetNeighbors():
            if nb.GetIdx() in exclude_set:
                attach_edges += 1
    if attach_edges != 1:
        return None
    try:
        # 严格以连接原子 root_idx 作为 SMILES 根，避免 Ar-O-CH2CH3 与 Ar-CH2CH2-OH 混淆
        return Chem.MolFragmentToSmiles(
            mol,
            atomsToUse=sorted(visited),
            rootedAtAtom=root_idx,
            canonical=True,
            isomericSmiles=False,
        )
    except Exception:
        return None


def _name_radical_zh(frag_smi):
    """将烷基/芳基/脂环基片段 SMILES 转为中文基团名（不含'基'以外多余词）"""
    if not frag_smi:
        return None
    known = {
        "C": "甲基", "CC": "乙基", "CCC": "正丙基", "CCCC": "正丁基",
        "CCCCC": "正戊基", "CCCCCC": "正己基", "CCCCCCC": "正庚基", "CCCCCCCC": "正辛基",
        "C(C)C": "异丙基", "CC(C)C": "异丁基", "C(C)CC": "仲丁基", "C(C)(C)C": "叔丁基",
        "CC(C)(C)C": "新戊基", "C=C": "乙烯基", "CC=C": "烯丙基", "C#C": "乙炔基",
        "c1ccccc1": "苯基", "Cc1ccccc1": "苄基", "CCc1ccccc1": "苯乙基",
        "C=Cc1ccccc1": "苯乙烯基",
        "C1CC1": "环丙基", "C1CCC1": "环丁基", "C1CCCC1": "环戊基", "C1CCCCC1": "环己基",
        "CCl": "氯甲基", "CBr": "溴甲基", "ClCCl": "二氯甲基", "C(Cl)(Cl)Cl": "三氯甲基",
        "C(F)(F)F": "三氟甲基",
        "CO": "羟甲基", "CCO": "羟乙基",
    }
    m = Chem.MolFromSmiles(frag_smi)
    can = Chem.MolToSmiles(m, canonical=True, isomericSmiles=False) if m else frag_smi
    if can in known:
        return known[can]
    # 尝试直链烷烃
    if m is not None and all(a.GetSymbol() == "C" and not a.GetIsAromatic() for a in m.GetAtoms()):
        if m.GetNumBonds() == m.GetNumAtoms() - 1 and all(a.GetDegree() <= 2 for a in m.GetAtoms()):
            n = m.GetNumAtoms()
            if n in _ALKYL_CN:
                return _ALKYL_CN[n] + "基"
    # 尝试取代苯基
    if m is not None and m.GetNumAtoms() >= 7:
        bn = _name_substituted_benzene(m)
        if bn and bn != "苯":
            if bn == "甲苯":
                return "甲苯基"
            return bn + "基" if not bn.endswith("基") else bn
    return None


def _name_acyl_prefix_zh(frag_smi):
    """将 R-C(=O)- 中 R（不含羰基碳）或完整 R-C(=O) 对应的酰基中文前缀"""
    if not frag_smi:
        return None
    m = Chem.MolFromSmiles(frag_smi)
    if m is None:
        return None
    can = Chem.MolToSmiles(m, canonical=True, isomericSmiles=False)
    exact_acyl = {
        "C": "乙", "CC": "丙", "CCC": "丁", "CCCC": "戊", "CCCCC": "己",
        "CCCCCC": "庚", "CCCCCCC": "辛", "CCCCCCCC": "壬", "CCCCCCCCC": "癸",
        "C(C)C": "异丁", "CC(C)C": "异戊", "C(C)(C)C": "新戊", "C(C)CC": "2-甲基丁",
        "C=C": "丙烯", "C=C(C)": "甲基丙烯", "C=CC": "巴豆",
        "CCl": "氯乙", "C(Cl)Cl": "二氯乙", "C(Cl)(Cl)Cl": "三氯乙",
        "C(F)(F)F": "三氟乙", "CBr": "溴乙",
        "c1ccccc1": "苯甲", "Cc1ccccc1": "苯乙", "CCc1ccccc1": "3-苯丙",
        "C=Cc1ccccc1": "肉桂",
        "C1CC1": "环丙烷甲", "C1CCC1": "环丁烷甲", "C1CCCC1": "环戊烷甲", "C1CCCCC1": "环己烷甲",
        "c1ccco1": "2-呋喃甲", "c1cccs1": "2-噻吩甲",
        "c1cccnc1": "烟", "c1ccncc1": "异烟",
    }
    if can in exact_acyl:
        return exact_acyl[can]
    # 直链 C2..C12 酰基
    if all(a.GetSymbol() == "C" and not a.GetIsAromatic() for a in m.GetAtoms()):
        if m.GetNumBonds() == m.GetNumAtoms() - 1 and all(a.GetDegree() <= 2 for a in m.GetAtoms()):
            total_c = m.GetNumAtoms() + 1
            if total_c in _ALKYL_CN:
                return _ALKYL_CN[total_c]
    # 取代苯甲酰基：如 COc1ccc(*)cc1 -> 4-甲氧基苯甲
    bn = _name_substituted_benzene(m)
    if bn:
        return None  # 取代苯甲酰基由取代苯环母体直接生成
    return None


def _format_subst_prefix(subst_list):
    """subst_list: [(pos, cn_name), ...] -> '2,4-二氯-5-甲基'"""
    if not subst_list:
        return ""
    by_name = {}
    for pos, nm in subst_list:
        by_name.setdefault(nm, []).append(pos)
    parts = []
    for nm, positions in sorted(by_name.items(), key=lambda kv: (min(kv[1]), kv[0])):
        positions = sorted(positions)
        pos_str = ",".join(str(p) for p in positions)
        mult = _CN_NUM.get(len(positions), str(len(positions)))
        parts.append(f"{pos_str}-{mult}{nm}")
    return "-".join(parts)


def _name_substituted_benzene(mol):
    """单苯环（6元独立芳碳环）系统命名，支持最小位次编号与常见母体优先序"""
    if mol is None:
        return None
    ri = mol.GetRingInfo()
    arom_rings = [r for r in ri.AtomRings() if len(r) == 6 and all(mol.GetAtomWithIdx(i).GetIsAromatic() and mol.GetAtomWithIdx(i).GetSymbol() == "C" for i in r)]
    if len(arom_rings) != 1:
        return None
    ring = list(arom_rings[0])
    ring_set = set(ring)
    # 确认没有并环共享芳环原子
    if sum(1 for r in ri.AtomRings() if set(r) & ring_set and set(r) != ring_set) > 0:
        return None

    # 提取 6 个位置上的取代基
    subs = {}  # ring_pos(0..5) -> (frag_smi)
    for pos, r_idx in enumerate(ring):
        a = mol.GetAtomWithIdx(r_idx)
        ext = [nb.GetIdx() for nb in a.GetNeighbors() if nb.GetIdx() not in ring_set]
        if len(ext) > 1:
            return None
        if len(ext) == 1:
            fs = _extract_group_smiles(mol, ext[0], ring_set)
            if fs is None:
                return None
            subs[pos] = fs

    if not subs:
        return "苯"

    # 尝试识别母体官能团
    parent_pos = None
    parent_prio = 999
    parent_name = None
    for pos, fs in subs.items():
        if fs in _BENZ_PARENT_BY_CAN:
            pr, nm = _BENZ_PARENT_BY_CAN[fs]
            if pr < parent_prio:
                parent_prio = pr
                parent_pos = pos
                parent_name = nm

    # 识别其他苯酯/苯酰胺/苯酮/苯醚等不在表里的母体
    if parent_pos is None:
        for pos, fs in subs.items():
            fm = Chem.MolFromSmiles(fs)
            if fm is None:
                continue
            # 识别芳酰氯 Ar-C(=O)Cl? 已覆盖；识别其它 Ar-C(=O)R / Ar-OC(=O)R / Ar-O-R
            if fs == "C(=O)Cl":
                parent_pos, parent_name = pos, "苯甲酰氯"
                break

    if parent_pos is not None:
        other_positions = [p for p in subs.keys() if p != parent_pos]
        if not other_positions:
            return parent_name
        # 将其余取代基映射到中文名（如果有未识别的取代基则放弃）
        mapped = {}
        for p in other_positions:
            nm = _SUBST_BY_CAN.get(subs[p])
            if not nm:
                return None
            mapped[p] = nm
        # 比较顺时针与逆时针编号，取最小位次元组（单取代 4- 对称等价）
        best_tuple = None
        best_assign = None
        for step in (1, -1):
            assign = []
            for p, nm in mapped.items():
                loc = ((p - parent_pos) * step) % 6 + 1
                assign.append((loc, nm))
            key = (tuple(sorted(x[0] for x in assign)), tuple(sorted(assign)))
            if best_tuple is None or key < best_tuple:
                best_tuple = key
                best_assign = assign
        # 常见对位/邻位/间位规范化（例如 1,4-二取代）
        prefix = _format_subst_prefix(best_assign)
        return f"{prefix}{parent_name}"

    # 无优先母体（如全卤代/多硝基/多烷氧基苯）：从所有 6 个环位及正反方向取最小位次
    mapped_all = {}
    for p, fs in subs.items():
        nm = _SUBST_BY_CAN.get(fs)
        if not nm:
            return None
        mapped_all[p] = nm
    best_tuple = None
    best_assign = None
    for start in range(6):
        if start not in mapped_all:
            continue
        for step in (1, -1):
            assign = []
            for p, nm in mapped_all.items():
                loc = ((p - start) * step) % 6 + 1
                assign.append((loc, nm))
            key = (tuple(sorted(x[0] for x in assign)), tuple(sorted(assign)))
            if best_tuple is None or key < best_tuple:
                best_tuple = key
                best_assign = assign
    return f"{_format_subst_prefix(best_assign)}苯"


def _name_aliphatic_and_common_zh(mol):
    """覆盖酰氯、酸酐、羧酸、酯、酰胺、腈、醛、酮、醇、醚、胺、格氏、有机锂、卤代烃、丙二烯的系统命名"""
    if mol is None or mol.GetNumAtoms() == 0:
        return None
    # 1. 酰氯 R-C(=O)Cl
    pat = Chem.MolFromSmarts("[CX3:1](=O)Cl")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            c_idx = hits[0][0]
            a_c = mol.GetAtomWithIdx(c_idx)
            r_nbs = [nb.GetIdx() for nb in a_c.GetNeighbors() if nb.GetSymbol() not in ("O", "Cl")]
            if len(r_nbs) == 1:
                r_smi = _extract_group_smiles(mol, r_nbs[0], {c_idx})
                ap = _name_acyl_prefix_zh(r_smi)
                if ap:
                    return f"{ap}酰氯"
                # 取代苯甲酰氯: R 为单取代/多取代苯基
                if r_smi:
                    rm = Chem.MolFromSmiles(r_smi)
                    if rm is not None:
                        bn = _name_substituted_benzene(rm)
                        if bn:
                            return "苯甲酰氯" if bn == "苯" else f"{bn}甲酰氯"
            elif len(r_nbs) == 0:
                return "甲酰氯"

    # 2. 对称/不对称酸酐 R-C(=O)OC(=O)-R'
    pat = Chem.MolFromSmarts("[CX3;!R:1](=O)[OX2;!R:2][CX3;!R:3](=O)")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            # SMARTS 原子顺序: 0=C1, 1=(=O), 2=O_mid, 3=C2, 4=(=O)
            c1, _, o_mid, c2, _ = hits[0]
            r1 = [nb.GetIdx() for nb in mol.GetAtomWithIdx(c1).GetNeighbors() if nb.GetIdx() != o_mid and nb.GetSymbol() != "O"]
            r2 = [nb.GetIdx() for nb in mol.GetAtomWithIdx(c2).GetNeighbors() if nb.GetIdx() != o_mid and nb.GetSymbol() != "O"]
            if len(r1) == 1 and len(r2) == 1:
                p1 = _name_acyl_prefix_zh(_extract_group_smiles(mol, r1[0], {c1}))
                p2 = _name_acyl_prefix_zh(_extract_group_smiles(mol, r2[0], {c2}))
                if p1 and p2:
                    return f"{p1}酸酐" if p1 == p2 else f"{p1}酸{p2}酸酐"

    # 3. 羧酸 R-C(=O)OH
    pat = Chem.MolFromSmarts("[CX3:1](=O)[OX2H1]")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            c_idx = hits[0][0]
            r_nbs = [nb.GetIdx() for nb in mol.GetAtomWithIdx(c_idx).GetNeighbors() if nb.GetSymbol() != "O"]
            if len(r_nbs) == 1:
                r_smi = _extract_group_smiles(mol, r_nbs[0], {c_idx})
                ap = _name_acyl_prefix_zh(r_smi)
                if ap:
                    return f"{ap}酸"

    # 4. 羧酸酯 R-C(=O)O-R'
    pat = Chem.MolFromSmarts("[CX3;!R:1](=O)[OX2;!R:2][#6:3]")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            # SMARTS 原子顺序: 0=C, 1=(=O), 2=O_ester, 3=R'_C
            c_idx, _, o_idx, _ = hits[0]
            r1 = [nb.GetIdx() for nb in mol.GetAtomWithIdx(c_idx).GetNeighbors() if nb.GetIdx() != o_idx and nb.GetSymbol() != "O"]
            r2 = [nb.GetIdx() for nb in mol.GetAtomWithIdx(o_idx).GetNeighbors() if nb.GetIdx() != c_idx]
            if len(r1) == 1 and len(r2) == 1:
                ap = _name_acyl_prefix_zh(_extract_group_smiles(mol, r1[0], {c_idx}))
                rp = _name_radical_zh(_extract_group_smiles(mol, r2[0], {o_idx}))
                if ap and rp:
                    est_rp = rp[:-1] if rp.endswith("基") else rp
                    if est_rp == "正丙":
                        est_rp = "丙"
                    elif est_rp == "正丁":
                        est_rp = "丁"
                    return f"{ap}酸{est_rp}酯"

    # 5. 伯/仲酰胺 R-C(=O)NHR' / R-C(=O)NH2
    pat = Chem.MolFromSmarts("[CX3;!R:1](=O)[NX3;!R:2]")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            # SMARTS 原子顺序: 0=C, 1=(=O), 2=N
            c_idx, _, n_idx = hits[0]
            r_nbs = [nb.GetIdx() for nb in mol.GetAtomWithIdx(c_idx).GetNeighbors() if nb.GetIdx() != n_idx and nb.GetSymbol() != "O"]
            n_nbs = [nb.GetIdx() for nb in mol.GetAtomWithIdx(n_idx).GetNeighbors() if nb.GetIdx() != c_idx]
            if len(r_nbs) == 1:
                ap = _name_acyl_prefix_zh(_extract_group_smiles(mol, r_nbs[0], {c_idx}))
                if ap:
                    if len(n_nbs) == 0:
                        return f"{ap}酰胺"
                    if len(n_nbs) == 1:
                        np = _name_radical_zh(_extract_group_smiles(mol, n_nbs[0], {n_idx}))
                        if np:
                            return f"N-{np}{ap}酰胺"

    # 6. 格氏试剂 R-MgX / 有机锂 R-Li
    pat = Chem.MolFromSmarts("[#6:1][Mg][Br,Cl,I:2]")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1 and mol.GetNumAtoms() >= 3:
            c_idx, mg_idx = hits[0][0], hits[0][1]
            hal_sym = mol.GetAtomWithIdx(hits[0][2]).GetSymbol()
            hal_cn = {"Br": "溴", "Cl": "氯", "I": "碘"}.get(hal_sym, hal_sym)
            rp = _name_radical_zh(_extract_group_smiles(mol, c_idx, {mg_idx}))
            if rp:
                return f"{rp}{hal_cn}化镁"

    pat = Chem.MolFromSmarts("[#6:1][Li:2]")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            c_idx, li_idx = hits[0]
            rp = _name_radical_zh(_extract_group_smiles(mol, c_idx, {li_idx}))
            if rp:
                return f"{rp}锂"

    # 7. 有机腈 R-CN / 醛 R-CHO / 醇 R-OH / 卤代烃 R-X
    if int(rdMolDescriptors.CalcNumRings(mol)) == 0:
        pat = Chem.MolFromSmarts("[#6:1][CX2:2]#N")
        if pat is not None:
            hits = mol.GetSubstructMatches(pat)
            if len(hits) == 1:
                ap = _name_acyl_prefix_zh(_extract_group_smiles(mol, hits[0][0], {hits[0][1]}))
                if ap:
                    return f"{ap}腈"
        pat = Chem.MolFromSmarts("[#6:1][CX3H1:2]=O")
        if pat is not None:
            hits = mol.GetSubstructMatches(pat)
            if len(hits) == 1:
                ap = _name_acyl_prefix_zh(_extract_group_smiles(mol, hits[0][0], {hits[0][1]}))
                if ap:
                    return f"{ap}醛"
        pat = Chem.MolFromSmarts("[#6:1][OX2H1:2]")
        if pat is not None:
            hits = mol.GetSubstructMatches(pat)
            if len(hits) == 1:
                rp = _name_radical_zh(_extract_group_smiles(mol, hits[0][0], {hits[0][1]}))
                if rp:
                    alc_rp = rp[:-1] if rp.endswith("基") else rp
                    return f"{alc_rp}醇"
        pat = Chem.MolFromSmarts("[#6:1][F,Cl,Br,I:2]")
        if pat is not None:
            hits = mol.GetSubstructMatches(pat)
            if len(hits) == 1:
                hal_cn = {"F": "氟", "Cl": "氯", "Br": "溴", "I": "碘"}[mol.GetAtomWithIdx(hits[0][1]).GetSymbol()]
                rp = _name_radical_zh(_extract_group_smiles(mol, hits[0][0], {hits[0][1]}))
                if rp:
                    return f"{rp}{hal_cn}"

    # 8. 丙二烯及其单取代衍生物 R-CH=C=CH2
    pat = Chem.MolFromSmarts("[#6:1]=[CX2:2]=[#6:3]")
    if pat is not None:
        hits = mol.GetSubstructMatches(pat)
        if len(hits) == 1:
            if mol.GetNumAtoms() == 3:
                return "丙二烯 (Allene)"
            c1, c2, c3 = hits[0]
            all_ext = []
            for ci in (c1, c3):
                for nb in mol.GetAtomWithIdx(ci).GetNeighbors():
                    if nb.GetIdx() != c2:
                        rp = _name_radical_zh(_extract_group_smiles(mol, nb.GetIdx(), {ci}))
                        if rp:
                            all_ext.append(rp)
            if len(all_ext) == 1:
                return f"{all_ext[0]}丙二烯"
    return None


_CN_CARBON_SYS = {
    1: "甲", 2: "乙", 3: "丙", 4: "丁", 5: "戊", 6: "己", 7: "庚", 8: "辛", 9: "壬", 10: "癸",
    11: "十一", 12: "十二", 13: "十三", 14: "十四", 15: "十五", 16: "十六", 17: "十七", 18: "十八",
    19: "十九", 20: "二十",
}


def _sys_carbon_cn(n):
    return _CN_CARBON_SYS.get(n, f"{n}碳")


def _sys_multi_cn(n):
    return "" if n <= 1 else _CN_NUM.get(n, str(n))


def _name_systematic_chinese_zh(mol):
    """通用系统中文有机命名器：覆盖离子盐、稠芳环/杂芳环母体、单/多环/桥环/笼状骨架与开链多官能团"""
    if mol is None or mol.GetNumAtoms() == 0:
        return None
    # 1. 多组分离子盐拆解
    frags = Chem.GetMolFrags(mol, asMols=True, sanitizeFrags=False)
    if len(frags) >= 2:
        org_frags, cations, anions = [], [], []
        metal_map = {"Na": "钠", "K": "钾", "Li": "锂", "Mg": "镁", "Zn": "锌", "Fe": "铁", "Cu": "铜", "Ca": "钙", "Al": "铝", "Ag": "银"}
        anion_map = {"Cl": "氯", "Br": "溴", "I": "碘", "F": "氟"}
        for fm in frags:
            try:
                Chem.SanitizeMol(fm)
            except Exception:
                pass
            q = sum(a.GetFormalCharge() for a in fm.GetAtoms())
            has_c = any(a.GetSymbol() == "C" for a in fm.GetAtoms())
            if has_c:
                org_frags.append(fm)
            elif fm.GetNumAtoms() == 1:
                sym = fm.GetAtomWithIdx(0).GetSymbol()
                if q > 0 and sym in metal_map:
                    cations.append(metal_map[sym])
                elif q < 0 and sym in anion_map:
                    anions.append(anion_map[sym])
            else:
                fs = Chem.MolToSmiles(fm, canonical=True)
                if q > 0 and fs == "[NH4+]":
                    cations.append("铵")
                elif q < 0:
                    if fs == "[OH-]": anions.append("氢氧根")
                    elif fs == "O=S(=O)([O-])[O-]": anions.append("硫酸根")
                    elif fs == "[O-]S(=O)[O-]": anions.append("亚硫酸根")
                    elif fs == "F[B-](F)(F)F": anions.append("四氟硼酸根")
                    elif fs == "[N-]=[N+]=[N-]": anions.append("叠氮")
        if len(org_frags) == 1:
            sub = org_frags[0]
            sub_f = rdMolDescriptors.CalcMolFormula(sub)
            has_diazo = sub.HasSubstructMatch(Chem.MolFromSmarts("[c][N+]#N"))
            base = name_organic_zh(sub, sub_f, _bare_ion=False)
            if has_diazo:
                an = anions[0] if anions else "盐"
                suffix = {"氯": "氯化物", "溴": "溴化物", "碘": "碘化物", "氟": "氟化物"}.get(an, an)
                # 提取芳基名称
                core = base.replace("苯", "苯")
                if "重氮" in core:
                    core = core.split("重氮")[0]
                return f"{core}重氮{suffix}"
            if cations:
                cat = cations[0]
                if base.endswith("酸"):
                    return f"{base}{cat}"
                if base.endswith("酚"):
                    return f"{base[:-1]}酚{cat}"
                if base.endswith("醇"):
                    return f"{base[:-1]}醇{cat}"
                return f"{base}{cat}盐"
            if anions:
                an = anions[0]
                if an in ("氯", "溴", "碘", "氟"):
                    return f"{an}化{base}"
                return f"{base}{an}"

    Chem.FastFindRings(mol)
    atoms = list(mol.GetAtoms())
    n_c = sum(1 for a in atoms if a.GetSymbol() == "C")
    if n_c == 0:
        return None
    n_rings = int(rdMolDescriptors.CalcNumRings(mol))
    n_arom = sum(1 for a in atoms if a.GetIsAromatic())
    n_br = sum(1 for a in atoms if a.GetSymbol() == "Br")
    n_cl = sum(1 for a in atoms if a.GetSymbol() == "Cl")
    n_f = sum(1 for a in atoms if a.GetSymbol() == "F")
    n_i = sum(1 for a in atoms if a.GetSymbol() == "I")
    n_si = sum(1 for a in atoms if a.GetSymbol() == "Si")
    n_b = sum(1 for a in atoms if a.GetSymbol() == "B")
    n_p = sum(1 for a in atoms if a.GetSymbol() == "P")
    n_s = sum(1 for a in atoms if a.GetSymbol() == "S")
    n_mg = sum(1 for a in atoms if a.GetSymbol() == "Mg")
    n_li = sum(1 for a in atoms if a.GetSymbol() == "Li")

    # 统计官能团数量
    def _cnt(sma):
        p = Chem.MolFromSmarts(sma)
        return len(mol.GetSubstructMatches(p)) if p is not None else 0

    n_acid = _cnt("[CX3](=O)[OX2H1]")
    n_sulfonic = _cnt("[SX4](=O)(=O)[OX2H1]")
    n_anh = _cnt("[#6;X3](=O)[#8;X2][#6;X3](=O)")
    n_carbonate = _cnt("[#8;X2][#6;X3](=O)[#8;X2]") if n_anh == 0 else 0
    n_acylcl = _cnt("[CX3](=O)Cl")
    n_ester = max(0, _cnt("[#6;X3](=O)[#8;X2][#6]") - 2 * n_carbonate)
    n_amide = _cnt("[CX3](=O)[NX3]")
    n_nitrile = _cnt("[CX2]#N")
    n_ald = _cnt("[CX3H1](=O)[#6,#1]")
    n_ketone = _cnt("[#6][CX3](=O)[#6]")
    n_phenol = _cnt("[c][OX2H1]")
    n_alc = _cnt("[CX4][OX2H1]")
    n_epox = _cnt("[OX2]1[#6][#6]1")
    n_nitro = _cnt("[N+](=O)[O-]")
    n_amine = _cnt("[NX3;H2,H1,H0;!$(NC=O);!$(N=O)]")
    n_imine = _cnt("[#6]=[NX2][#6]")
    n_thiol = _cnt("[#6][SX2H1]")
    n_ether = _cnt("[#6][OX2][#6]") - n_ester - n_anh - n_epox - 2 * n_carbonate
    if n_ether < 0:
        n_ether = 0
    n_allene = _cnt("[#6]=[CX2]=[#6]")
    n_cc_dbl = sum(1 for b in mol.GetBonds() if not b.GetIsAromatic() and b.GetBondTypeAsDouble() == 2.0
                   and b.GetBeginAtom().GetSymbol() == "C" and b.GetEndAtom().GetSymbol() == "C")
    n_cc_trp = sum(1 for b in mol.GetBonds() if not b.GetIsAromatic() and b.GetBondTypeAsDouble() == 3.0
                   and b.GetBeginAtom().GetSymbol() == "C" and b.GetEndAtom().GetSymbol() == "C")

    # 2. 常见稠芳环/杂芳环/脂杂环/笼状母体（按特异性从高到低排列）
    hetero_parents = [
        ("[#8;X2;R]1[#6;X3;R](=O)[#8;X2;R][c:1][c:2]1", "苯并[1,3]二氧杂环戊烯-2-酮"),
        ("c1ccc2c(c1)OCO2", "1,3-苯并二氧杂环戊烯"),
        ("c1ccc2c(c1)OCCO2", "1,4-苯并二氧六环"),
        ("O=c1ccc2ccccc2o1", "香豆素"),
        ("O=c1ccoc2ccccc12", "色酮"),
        ("c1ccc2c(c1)CCCO2", "色满"),
        ("c1ccc2c(c1)CCO2", "2,3-二氢苯并呋喃"),
        ("c1ccc2occc2c1", "苯并呋喃"),
        ("c1ccc2sccc2c1", "苯并噻吩"),
        ("c1ccc2ocnc2c1", "苯并噁唑"),
        ("c1ccc2[nH]cnc2c1", "苯并咪唑"),
        ("c1ccc2scnc2c1", "苯并噻唑"),
        ("c1ccc2c(c1)CCCN2", "1,2,3,4-四氢喹啉"),
        ("c1ccc2c(c1)CCNC2", "1,2,3,4-四氢异喹啉"),
        ("c1ccc2c(c1)CCC2", "茚满"),
        ("c1ccc2c(c1)CCCC2", "1,2,3,4-四氢萘"),
        ("c1ccc2c(c1)Cc1ccccc1-2", "芴"),
        ("c1ccc2nc3ccccc3cc2c1", "吖啶"),
        ("c1ccc2c(c1)[nH]c1ccccc12", "咔唑"),
        ("c1ccc2c(c1)cc1ccccc1c2", "蒽"),
        ("c1ccc2c(c1)ccc1ccccc12", "菲"),
        ("c1ccc2ccccc2c1", "萘"),
        ("c1cccc2cccc12", "薁"),
        ("c1ccc2ncccc2c1", "喹啉"),
        ("c1ccc2cnccc2c1", "异喹啉"),
        ("c1ccc2[nH]ccc2c1", "吲哚"),
        ("c1ccncc1", "吡啶"),
        ("c1cncnc1", "嘧啶"),
        ("c1cnccn1", "吡嗪"),
        ("c1ccnnc1", "哒嗪"),
        ("c1ccoc1", "呋喃"),
        ("c1ccsc1", "噻吩"),
        ("c1cc[nH]c1", "吡咯"),
        ("c1c[nH]cn1", "咪唑"),
        ("c1cn[nH]c1", "吡唑"),
        ("c1ccon1", "异噁唑"),
        ("c1cocn1", "噁唑"),
        ("c1cscn1", "噻唑"),
    ]
    parent_stem = None
    if n_arom >= 5:
        for sma, nm in hetero_parents:
            p = Chem.MolFromSmarts(sma)
            if p is not None and mol.HasSubstructMatch(p):
                parent_stem = nm
                break

    # 3. 决定 IUPAC 优先序主官能团后缀
    if n_mg > 0:
        if n_br > 0:
            main_suffix = "溴化镁"; n_br -= 1
        elif n_cl > 0:
            main_suffix = "氯化镁"; n_cl -= 1
        elif n_i > 0:
            main_suffix = "碘化镁"; n_i -= 1
        else:
            main_suffix = "镁试剂"
    elif n_li > 0:
        main_suffix = "锂"
    elif n_b > 0 and n_alc + n_phenol >= 2:
        main_suffix = "硼酸"
    elif n_acid > 0:
        main_suffix = f"{_sys_multi_cn(n_acid)}{'羧酸' if n_rings > 0 or parent_stem else '酸'}"
    elif n_sulfonic > 0:
        main_suffix = f"{_sys_multi_cn(n_sulfonic)}磺酸"
    elif n_anh > 0:
        main_suffix = "酸酐"
    elif n_acylcl > 0:
        main_suffix = f"{_sys_multi_cn(n_acylcl)}酰氯"
        n_cl = max(0, n_cl - n_acylcl)
    elif n_carbonate > 0:
        _cyc_carb = _cnt("[#8;X2;R][#6;X3;R](=O)[#8;X2;R]") > 0
        if n_carbonate == 1:
            main_suffix = "环状碳酸酯" if _cyc_carb else "碳酸酯"
        else:
            main_suffix = f"{_sys_multi_cn(n_carbonate)}碳酸酯"
    elif n_ester > 0:
        main_suffix = "酸酯" if n_ester == 1 else f"{_sys_multi_cn(n_ester)}羧酸酯"
    elif n_amide > 0:
        main_suffix = f"{_sys_multi_cn(n_amide)}酰胺"
    elif n_nitrile > 0:
        main_suffix = f"{_sys_multi_cn(n_nitrile)}腈"
    elif n_ald > 0:
        main_suffix = f"{_sys_multi_cn(n_ald)}醛"
    elif n_ketone > 0:
        main_suffix = f"{_sys_multi_cn(n_ketone)}酮"
    elif n_phenol > 0:
        main_suffix = f"{_sys_multi_cn(n_phenol)}酚"
    elif n_alc > 0:
        main_suffix = f"{_sys_multi_cn(n_alc)}醇"
    elif n_epox > 0:
        main_suffix = "环氧化物"
    elif n_imine > 0:
        main_suffix = "亚胺"
    elif n_amine > 0:
        main_suffix = f"{_sys_multi_cn(n_amine)}胺"
    elif n_thiol > 0:
        main_suffix = f"{_sys_multi_cn(n_thiol)}硫醇"
    elif n_ether > 0 and n_cc_dbl == 0 and n_cc_trp == 0:
        main_suffix = "醚"
    elif n_allene > 0:
        main_suffix = "丙二烯"
    else:
        main_suffix = "烷"

    # 4. 构造取代基前缀
    subs = []
    if n_br > 0: subs.append(f"{_sys_multi_cn(n_br)}溴")
    if n_cl > 0: subs.append(f"{_sys_multi_cn(n_cl)}氯")
    if n_f > 0: subs.append(f"{_sys_multi_cn(n_f)}氟")
    if n_i > 0: subs.append(f"{_sys_multi_cn(n_i)}碘")
    if n_nitro > 0: subs.append(f"{_sys_multi_cn(n_nitro)}硝基")
    if n_si > 0: subs.append(f"{_sys_multi_cn(n_si)}硅基")
    if n_p > 0 and "磷" not in main_suffix: subs.append(f"{_sys_multi_cn(n_p)}膦基")
    if n_s > 0 and n_sulfonic == 0 and n_thiol == 0 and parent_stem not in ("噻吩", "噻唑"):
        subs.append(f"{_sys_multi_cn(n_s)}硫")
    # 次级官能团前缀
    is_top_acid = "酸" in main_suffix and "酯" not in main_suffix
    is_top_ketone = "酮" in main_suffix
    if (is_top_acid or is_top_ketone or "醛" in main_suffix or "腈" in main_suffix or "酯" in main_suffix) and (n_phenol + n_alc) > 0:
        subs.append(f"{_sys_multi_cn(n_phenol + n_alc)}羟基")
    if (is_top_acid or is_top_ketone or "醛" in main_suffix or "腈" in main_suffix) and n_amine > 0 and parent_stem not in ("吡啶", "喹啉", "异喹啉", "吲哚", "咔唑", "吡咯", "嘧啶", "咪唑", "吡唑", "异噁唑", "噻唑"):
        subs.append(f"{_sys_multi_cn(n_amine)}氨基")
    if is_top_acid and n_ketone > 0:
        subs.append(f"{_sys_multi_cn(n_ketone)}氧代")
    if is_top_acid and n_ald > 0:
        subs.append(f"{_sys_multi_cn(n_ald)}甲酰基")
    if is_top_acid and n_nitrile > 0:
        subs.append(f"{_sys_multi_cn(n_nitrile)}氰基")

    sub_prefix = "-".join(subs)
    if sub_prefix and not sub_prefix.endswith("基") and not sub_prefix.endswith("代"):
        sub_prefix = sub_prefix + "代"

    # 5. 骨架词干 + 不饱和后缀 + 主后缀
    unsat = ""
    if n_allene == 0:
        if n_cc_dbl > 0 and n_cc_trp > 0:
            unsat = f"{_sys_multi_cn(n_cc_dbl)}烯{_sys_multi_cn(n_cc_trp)}炔"
        elif n_cc_dbl > 0:
            unsat = f"{_sys_multi_cn(n_cc_dbl)}烯"
        elif n_cc_trp > 0:
            unsat = f"{_sys_multi_cn(n_cc_trp)}炔"
    if unsat and main_suffix == "烷":
        main_suffix = ""

    if parent_stem is not None:
        if main_suffix == "烷":
            main_suffix = ""
        # 稠环/杂芳环若还有额外饱和碳且是简单芳环母体
        return f"{sub_prefix}{parent_stem}{unsat}{main_suffix}"

    ring_prefix_map = {0: "", 1: "环", 2: "双环", 3: "三环", 4: "四环", 5: "五环", 6: "六环"}
    n_ring_c = sum(1 for a in atoms if a.GetSymbol() == "C" and a.IsInRing())
    n_exo_c = n_c - n_ring_c
    if n_arom >= 6 and n_rings >= 2:
        # 避免把环碳与侧链碳相加误拼成 "芳基环十一胺"
        if n_exo_c > 0:
            return f"{sub_prefix}取代{_sys_carbon_cn(n_exo_c)}基多环芳{main_suffix if main_suffix != '烷' else '烃'}"
        ring_prefix = "多环芳"
    elif n_arom >= 6:
        ring_prefix = "苯"
    else:
        ring_prefix = ring_prefix_map.get(n_rings, "多环")

    c_stem = _sys_carbon_cn(n_c)
    if n_allene > 0 and n_rings == 0:
        return f"{sub_prefix}{'丙二烯' if n_c == 3 else c_stem + '二烯'}"
    if n_arom >= 6 and n_rings == 1 and ring_prefix == "苯":
        if n_exo_c > 0:
            return f"{sub_prefix}苯基{_sys_carbon_cn(n_exo_c)}{unsat}{main_suffix}"
        return f"{sub_prefix}苯{'' if main_suffix == '烷' else main_suffix}"
    if n_arom >= 6 and n_rings >= 2:
        return f"{sub_prefix}{ring_prefix}{'' if main_suffix == '烷' else main_suffix}" if main_suffix != "烷" else f"{sub_prefix}多环芳烃"
    if n_rings >= 1 and n_c <= 2 and n_n >= 1:
        return f"{sub_prefix}含氮杂环{'' if main_suffix == '烷' else main_suffix}"
    return f"{sub_prefix}{ring_prefix}{c_stem}{unsat}{main_suffix}"


# 环母体 + 环外侧链拆分命名表（按特异性从高到低）
_RING_PARENT_SPECS = [
    ("[#8;X2;R]1[#6;X3;R](=O)[#8;X2;R][c][c]1", "苯并[1,3]二氧杂环戊烯-2-酮", True),
    ("c1ccc2c(c1)OCO2", "1,3-苯并二氧杂环戊烯", False),
    ("c1ccc2c(c1)OCCO2", "1,4-苯并二氧六环", False),
    ("O=c1ccc2ccccc2o1", "香豆素", False),
    ("O=c1ccoc2ccccc12", "色酮", False),
    ("c1ccc2c(c1)CCCO2", "色满", False),
    ("c1ccc2c(c1)CCO2", "2,3-二氢苯并呋喃", False),
    ("c1ccc2occc2c1", "苯并呋喃", False),
    ("c1ccc2sccc2c1", "苯并噻吩", False),
    ("c1ccc2ocnc2c1", "苯并噁唑", False),
    ("c1ccc2[nH]cnc2c1", "苯并咪唑", False),
    ("c1ccc2scnc2c1", "苯并噻唑", False),
    ("c1ccc2c(c1)CCCN2", "1,2,3,4-四氢喹啉", False),
    ("c1ccc2c(c1)CCNC2", "1,2,3,4-四氢异喹啉", False),
    ("c1ccc2c(c1)CCC2", "茚满", False),
    ("c1ccc2c(c1)CCCC2", "1,2,3,4-四氢萘", False),
    ("c1ccc2c(c1)Cc1ccccc1-2", "芴", False),
    ("c1ccc2nc3ccccc3cc2c1", "吖啶", False),
    ("c1ccc2c(c1)[nH]c1ccccc12", "咔唑", False),
    ("c1ccc2c(c1)cc1ccccc1c2", "蒽", False),
    ("c1ccc2c(c1)ccc1ccccc12", "菲", False),
    ("c1ccc2ccccc2c1", "萘", False),
    ("c1cccc2cccc12", "薁", False),
    ("c1ccc2ncccc2c1", "喹啉", False),
    ("c1ccc2cnccc2c1", "异喹啉", False),
    ("c1ccc2[nH]ccc2c1", "吲哚", False),
    ("C12CC3CC(C1)CC(C2)C3", "金刚烷", False),
    ("C1CC2CCC1C2", "降冰片烷", False),
    ("C12C3C4C1C1C2C3C41", "立方烷", False),
    ("c1ccncc1", "吡啶", False),
    ("c1cncnc1", "嘧啶", False),
    ("c1cnccn1", "吡嗪", False),
    ("c1ccnnc1", "哒嗪", False),
    ("c1ccoc1", "呋喃", False),
    ("c1ccsc1", "噻吩", False),
    ("c1cc[nH]c1", "吡咯", False),
    ("c1c[nH]cn1", "咪唑", False),
    ("c1cn[nH]c1", "吡唑", False),
    ("c1ccon1", "异噁唑", False),
    ("c1cocn1", "噁唑", False),
    ("c1cscn1", "噻唑", False),
    ("c1nn[nH]n1", "四唑", False),
    ("c1nnn[nH]1", "四唑", False),
    ("c1nc[nH]n1", "1,2,4-三唑", False),
    ("c1cn[nH]n1", "1,2,3-三唑", False),
    ("c1nnco1", "1,3,4-噁二唑", False),
    ("c1nncs1", "1,3,4-噻二唑", False),
    ("c1ncncn1", "1,3,5-三嗪", False),
    ("c1nncnn1", "1,2,4,5-四嗪", False),
    ("C1COCCO1", "1,4-二氧六环", False),
    ("C1COCCN1", "吗啉", False),
    ("C1CNCCN1", "哌嗪", False),
    ("C1CCNCC1", "哌啶", False),
    ("C1CCNC1", "吡咯烷", False),
    ("C1CCOCC1", "四氢吡喃", False),
    ("C1CCOC1", "四氢呋喃", False),
    ("C1COCO1", "1,3-二氧戊环", False),
    ("c1ccc(-c2ccccc2)cc1", "联苯", False),
    ("c1ccccc1", "苯", False),
]

_COMPILED_RING_PARENT_SPECS = []
for _sma, _nm, _need_full_benz in _RING_PARENT_SPECS:
    _pat = Chem.MolFromSmarts(_sma)
    if _pat is not None:
        _COMPILED_RING_PARENT_SPECS.append((_pat, _nm, _need_full_benz))


def _expand_fused_ring_atoms(mol, seed_atoms):
    """若母体 SMARTS 仅命中苯并杂环的一部分（如碳酸酯五元环），把稠合苯环及环外双键 =O/=S 一并纳入核心"""
    core = set(seed_atoms)
    ri = mol.GetRingInfo()
    atom_rings = ri.AtomRings()
    changed = True
    while changed:
        changed = False
        for ring in atom_rings:
            rset = set(ring)
            if len(rset & core) >= 2 and not rset.issubset(core):
                core.update(rset)
                changed = True
    # 纳入直接相连的环外 =O / =S（如香豆素、苯并[1,3]二氧杂环戊烯-2-酮的羰基氧）
    extra_dbl = set()
    for idx in core:
        a = mol.GetAtomWithIdx(idx)
        for b in a.GetBonds():
            nb = b.GetOtherAtom(a)
            if nb.GetIdx() not in core and not nb.IsInRing() and b.GetBondTypeAsDouble() == 2.0 and nb.GetSymbol() in ("O", "S"):
                extra_dbl.add(nb.GetIdx())
    core.update(extra_dbl)
    return core


def _extract_sidechain_group(mol, core_atoms, start_atom_idx):
    """BFS 提取与核心环系相连的一个环外侧链原子集合（不进入其它 core_atoms）"""
    visited = set()
    q = [start_atom_idx]
    visited.add(start_atom_idx)
    while q:
        cur = q.pop(0)
        for nb in mol.GetAtomWithIdx(cur).GetNeighbors():
            ni = nb.GetIdx()
            if ni in core_atoms or ni in visited:
                continue
            visited.add(ni)
            q.append(ni)
    return visited


def _sidechain_simple_name(mol, sc_atoms, attach_idx):
    """识别常见简单环外取代基（前缀名）及简单主后缀（如甲醛/甲酸/甲腈）"""
    n = len(sc_atoms)
    a0 = mol.GetAtomWithIdx(attach_idx)
    s0 = a0.GetSymbol()
    syms = sorted(mol.GetAtomWithIdx(i).GetSymbol() for i in sc_atoms)
    if n == 1:
        simple1 = {
            "C": "甲基", "F": "氟", "Cl": "氯", "Br": "溴", "I": "碘",
            "O": "羟基", "N": "氨基", "S": "巯基",
        }
        return simple1.get(s0)
    # 常用简单 2~5 原子基团
    if syms == ["C", "C"] and s0 == "C":
        b = next((x for x in a0.GetBonds() if x.GetOtherAtomIdx(attach_idx) in sc_atoms), None)
        if b is not None:
            bo = b.GetBondTypeAsDouble()
            if bo == 1.0: return "乙基"
            if bo == 2.0: return "乙烯基"
            if bo == 3.0: return "乙炔基"
    if syms == ["C", "O"]:
        if s0 == "O": return "甲氧基"
        if s0 == "C": return "甲酰基"
    if syms == ["C", "N"] and s0 == "C":
        b = next((x for x in a0.GetBonds() if x.GetOtherAtomIdx(attach_idx) in sc_atoms), None)
        if b is not None and b.GetBondTypeAsDouble() == 3.0:
            return "氰基"
        return "氨甲基"
    if syms == ["C", "C", "O"] and s0 == "O":
        return "乙氧基"
    if syms == ["C", "C", "O"] and s0 == "C":
        for i in sc_atoms:
            if mol.GetAtomWithIdx(i).GetSymbol() == "O" and any(b.GetBondTypeAsDouble() == 2.0 for b in mol.GetAtomWithIdx(i).GetBonds()):
                return "乙酰基" if i in [nb.GetIdx() for nb in a0.GetNeighbors()] else "甲酰甲基"
        return "羟乙基"
    if syms == ["C", "O", "O"] and s0 == "C":
        return "羧基"
    if syms == ["N", "O", "O"] and s0 == "N":
        return "硝基"
    if syms == ["C", "N"] and s0 == "N":
        return "甲氨基"
    if syms == ["C", "C", "N"] and s0 == "N":
        deg_c = sum(1 for nb in a0.GetNeighbors() if nb.GetIdx() in sc_atoms and nb.GetSymbol() == "C")
        return "二甲氨基" if deg_c == 2 else "乙氨基"
    if syms == ["C", "Cl"] and s0 == "C":
        return "氯甲基"
    if syms == ["Br", "C"] and s0 == "C":
        return "溴甲基"
    if syms == ["C", "Cl", "O"] and s0 == "O":
        return "氯甲氧基"
    if syms == ["C", "C", "Cl", "O"] and s0 == "O":
        return "2-氯乙氧基"
    if syms == ["C", "C", "C"] and s0 == "C":
        has_dbl = any(mol.GetBondBetweenAtoms(i, j) is not None and mol.GetBondBetweenAtoms(i, j).GetBondTypeAsDouble() == 2.0
                      for i in sc_atoms for j in sc_atoms if i < j)
        deg = sum(1 for nb in a0.GetNeighbors() if nb.GetIdx() in sc_atoms)
        if has_dbl:
            return "烯丙基"
        return "异丙基" if deg == 2 else "丙基"
    if syms == ["C", "C", "C", "C"] and s0 == "C":
        deg = sum(1 for nb in a0.GetNeighbors() if nb.GetIdx() in sc_atoms)
        return "叔丁基" if deg == 3 else "丁基"
    if syms == ["C", "C", "O", "O"] and s0 == "C":
        has_oh = any(
            mol.GetAtomWithIdx(i).GetSymbol() == "O"
            and sum(1 for nb in mol.GetAtomWithIdx(i).GetNeighbors() if nb.GetIdx() in sc_atoms) == 1
            and any(b.GetBondTypeAsDouble() == 1.0 for b in mol.GetAtomWithIdx(i).GetBonds())
            for i in sc_atoms
        )
        if has_oh:
            return None
        if any(mol.GetAtomWithIdx(nb.GetIdx()).GetSymbol() == "O" for nb in a0.GetNeighbors() if nb.GetIdx() in sc_atoms):
            return "甲氧羰基"
        return None
    if syms == ["C", "C", "C", "O", "O"] and s0 == "C":
        has_oh = any(
            mol.GetAtomWithIdx(i).GetSymbol() == "O"
            and sum(1 for nb in mol.GetAtomWithIdx(i).GetNeighbors() if nb.GetIdx() in sc_atoms) == 1
            and any(b.GetBondTypeAsDouble() == 1.0 for b in mol.GetAtomWithIdx(i).GetBonds())
            for i in sc_atoms
        )
        if has_oh:
            return None
        if any(mol.GetAtomWithIdx(nb.GetIdx()).GetSymbol() == "O" for nb in a0.GetNeighbors() if nb.GetIdx() in sc_atoms):
            return "乙氧羰基"
        return None
    if len(sc_atoms) == 6 and all(
        mol.GetAtomWithIdx(i).GetSymbol() == "C" and mol.GetAtomWithIdx(i).GetIsAromatic()
        for i in sc_atoms
    ):
        return "苯基"
    return None


def _longest_carbon_chain_from(mol, sc_atoms, attach_idx):
    """在环外侧链中找从 attach_idx 出发的最长无环碳链，返回原子索引列表"""
    if mol.GetAtomWithIdx(attach_idx).GetSymbol() != "C":
        return []
    best = [attach_idx]
    def _dfs(cur, path):
        nonlocal best
        if len(path) > len(best):
            best = list(path)
        for nb in mol.GetAtomWithIdx(cur).GetNeighbors():
            ni = nb.GetIdx()
            if ni in sc_atoms and ni not in path and nb.GetSymbol() == "C":
                path.append(ni)
                _dfs(ni, path)
                path.pop()
    _dfs(attach_idx, [attach_idx])
    return best


def _name_functional_sidechain_parent(mol, core_name, sc_atoms, attach_idx, other_prefix=""):
    """以含官能团的环外碳链作为母链、环母体作为取代基命名（如 N-甲基-1-(1,3-苯并二氧杂环戊烯基)丙-2-胺）"""
    chain = _longest_carbon_chain_from(mol, sc_atoms, attach_idx)
    if not chain or len(chain) > 10:
        return None
    # 检查侧链中是否有其它独立环
    if any(mol.GetAtomWithIdx(i).IsInRing() for i in sc_atoms):
        return None

    chain_set = set(chain)
    # 识别链上各主官能团及其位次（从 1 开始计，以离 attach_idx 最远或官能团优先端编号）
    acids, alds, ketones, alcohols, amines = [], [], [], [], []
    n_subst_raw = []
    double_bonds = []
    triple_bonds = []

    for pos, ci in enumerate(chain):
        atom = mol.GetAtomWithIdx(ci)
        dbl_o, oh_o, or_o, amine_n = 0, 0, 0, None
        for b in atom.GetBonds():
            nb = b.GetOtherAtom(atom)
            ni = nb.GetIdx()
            if ni not in sc_atoms:
                continue
            sym = nb.GetSymbol()
            bo = b.GetBondTypeAsDouble()
            if sym == "O" and bo == 2.0:
                dbl_o += 1
            elif sym == "O" and bo == 1.0:
                if sum(1 for x in nb.GetNeighbors() if x.GetIdx() in sc_atoms) == 1:
                    oh_o += 1
                else:
                    or_o += 1
            elif sym == "N" and bo == 1.0 and ni not in chain_set:
                amine_n = ni
        if dbl_o >= 1 and oh_o >= 1:
            acids.append(pos)
        elif dbl_o >= 1 and pos in (0, len(chain) - 1) and sum(1 for x in atom.GetNeighbors() if x.GetIdx() in chain_set) == 1:
            alds.append(pos)
        elif dbl_o >= 1:
            ketones.append(pos)
        elif oh_o >= 1:
            alcohols.append(pos)
        if amine_n is not None:
            amines.append((pos, amine_n))
            for nb in mol.GetAtomWithIdx(amine_n).GetNeighbors():
                if nb.GetIdx() != ci and nb.GetIdx() in sc_atoms and nb.GetSymbol() == "C":
                    sub_n = _extract_sidechain_group(mol, {amine_n}, nb.GetIdx())
                    nm = _sidechain_simple_name(mol, sub_n, nb.GetIdx())
                    if nm:
                        n_subst_raw.append(nm)

    for k in range(len(chain) - 1):
        b = mol.GetBondBetweenAtoms(chain[k], chain[k + 1])
        if b is not None:
            if b.GetBondTypeAsDouble() == 2.0:
                double_bonds.append(k)
            elif b.GetBondTypeAsDouble() == 3.0:
                triple_bonds.append(k)

    # 决定母链主官能团
    fg_type = None
    fg_pos = None
    if acids:
        fg_type, fg_pos = "酸", acids[0]
    elif alds:
        fg_type, fg_pos = "醛", alds[0]
    elif ketones:
        fg_type, fg_pos = "酮", ketones[0]
    elif amines:
        fg_type, fg_pos = "胺", amines[0][0]
    elif alcohols:
        fg_type, fg_pos = "醇", alcohols[0]
    else:
        return None

    # 确定编号方向：使主官能团编号最小
    n_len = len(chain)
    if (fg_pos + 1) <= (n_len - fg_pos):
        ring_loc = 1
        fg_loc = fg_pos + 1
    else:
        ring_loc = n_len
        fg_loc = n_len - fg_pos

    c_stem = _sys_carbon_cn(n_len)
    unsat = ""
    if double_bonds:
        unsat = f"{_sys_multi_cn(len(double_bonds))}烯"
    elif triple_bonds:
        unsat = f"{_sys_multi_cn(len(triple_bonds))}炔"

    prefix_parts = []
    if n_subst_raw:
        n_cnt_map = {}
        for snm in n_subst_raw:
            n_cnt_map[snm] = n_cnt_map.get(snm, 0) + 1
        for snm, cnt in n_cnt_map.items():
            if cnt == 1:
                prefix_parts.append(f"N-{snm}")
            elif cnt == 2:
                prefix_parts.append(f"N,N-二{snm}")
            else:
                loc = ",".join(["N"] * cnt)
                prefix_parts.append(f"{loc}-{_sys_multi_cn(cnt)}{snm}")
    if other_prefix:
        prefix_parts.append(other_prefix)
    prefix_parts.append(f"{ring_loc}-苯基" if core_name == "苯" else f"{ring_loc}-({core_name}基)")
    prefix = "-".join(prefix_parts)

    if fg_type in ("酸", "醛"):
        return f"{prefix}{c_stem}{unsat}{fg_type}"
    if n_len <= 2 and not unsat:
        return f"{prefix}{c_stem}{fg_type}"
    return f"{prefix}{c_stem}{unsat}-{fg_loc}-{fg_type}"


def _name_ring_plus_sidechain_zh(mol):
    """通用环母体 + 环外侧链拆分命名器，彻底消除 '芳基环十一胺' 等伪占位符"""
    if mol is None or mol.GetNumAtoms() < 4:
        return None
    if len(Chem.GetMolFrags(mol)) >= 2:
        return None
    Chem.FastFindRings(mol)
    for pat, nm, _full in _COMPILED_RING_PARENT_SPECS:
        if not mol.HasSubstructMatch(pat):
            continue
        match = mol.GetSubstructMatch(pat)
        # 严格校验：对于纯母体骨架，防止降冰片烷/金刚烷/立方烷等桥环笼状子结构吞噬更大的五环/笼状酮
        if nm in ("降冰片烷", "金刚烷", "立方烷"):
            total_ring_atoms = sum(1 for a in mol.GetAtoms() if a.IsInRing())
            if total_ring_atoms != len(match):
                continue
        core = _expand_fused_ring_atoms(mol, match)
        # 跳过纯母体本身（交给前面字典/系统名处理）
        if len(core) == mol.GetNumAtoms():
            return nm
        # 收集从 core 伸出的环外侧链
        sidechains = []
        seen_starts = set()
        for ci in sorted(core):
            for nb in mol.GetAtomWithIdx(ci).GetNeighbors():
                ni = nb.GetIdx()
                if ni in core or ni in seen_starts:
                    continue
                seen_starts.add(ni)
                sc_atoms = _extract_sidechain_group(mol, core, ni)
                sidechains.append((ni, sc_atoms))
        if not sidechains:
            return nm

        simple_subs = []
        suffix_fg = None
        complex_scs = []
        for attach_idx, sc_atoms in sidechains:
            sname = _sidechain_simple_name(mol, sc_atoms, attach_idx)
            if sname == "甲酰基" and suffix_fg is None:
                suffix_fg = "甲醛"
            elif sname == "羧基" and suffix_fg is None:
                suffix_fg = "甲酸"
            elif sname == "氰基" and suffix_fg is None:
                suffix_fg = "甲腈"
            elif sname is not None:
                simple_subs.append(sname)
            else:
                complex_scs.append((attach_idx, sc_atoms))

        # 合并同名简单取代基
        cnt_map = {}
        for s in simple_subs:
            cnt_map[s] = cnt_map.get(s, 0) + 1
        sub_tokens = [f"{_sys_multi_cn(c)}{k}" for k, c in cnt_map.items()]
        other_prefix = "-".join(sub_tokens)

        if len(complex_scs) == 1:
            att, sca = complex_scs[0]
            sc_name = _name_functional_sidechain_parent(mol, nm, sca, att, other_prefix=other_prefix)
            if sc_name:
                return sc_name

        # 无复杂官能团侧链时直接拼 <取代基><母体><官能团后缀>
        if not complex_scs:
            base = nm
            if other_prefix:
                if other_prefix[0].isdigit() or nm[0].isdigit():
                    base = f"{other_prefix}-{nm}"
                else:
                    base = f"{other_prefix}{nm}"
            return f"{base}{suffix_fg or ''}"

        # 若有多条复杂侧链，按环外总碳数合理描述（不再拼成 "芳基环十一胺"）
        exo_c = sum(1 for a in mol.GetAtoms() if a.GetSymbol() == "C" and a.GetIdx() not in core)
        prefix = f"{other_prefix}-" if other_prefix else ""
        if exo_c > 0:
            return f"{prefix}取代{_sys_carbon_cn(exo_c)}基{nm}{suffix_fg or ''}"
        return f"{prefix}{nm}{suffix_fg or ''}"
    return None


def name_organic_zh(mol, formula, _bare_ion=True):
    """系统化中文有机命名管线：DB 权威名 -> 精确词典 -> 单片段裸离子 -> 取代苯环 -> 脂肪/脂环/常见官能团 -> 通用系统中文名 -> 无占位符兜底"""
    if mol is None:
        return f"未知结构 {formula}"
    try:
        can = Chem.MolToSmiles(mol, canonical=True)
        flat = Chem.MolToSmiles(mol, canonical=True, isomericSmiles=False)
    except Exception:
        can, flat = "", ""

    # 1. 同目录 reactions.db 权威名
    db_exact, db_flat = _load_db_name_map()
    if can in db_exact:
        return db_exact[can]
    if flat in db_flat:
        return db_flat[flat]

    # 2. 高频库外中间体精确词典
    if can in EXACT_ZH_NAMES:
        return EXACT_ZH_NAMES[can]
    if flat in EXACT_ZH_NAMES:
        return EXACT_ZH_NAMES[flat]

    # 2.5. 单片段净电荷不为零的有机裸离子命名（严格排除多片段盐与净电荷为 0 的两性离子）
    if _bare_ion and "." not in can:
        net_q = sum(a.GetFormalCharge() for a in mol.GetAtoms())
        if net_q != 0:
            base = name_organic_zh(mol, formula, _bare_ion=False)
            if base:
                def _has_sma(sma):
                    p = Chem.MolFromSmarts(sma)
                    return p is not None and mol.HasSubstructMatch(p)

                if _has_sma("[c][N+]#N"):
                    core = base.split("重氮")[0]
                    return f"{core}重氮正离子"
                if _has_sma("[nH+,n+]1ccccc1"):
                    if "鎓" not in base and "正离子" not in base:
                        return f"{base}鎓正离子"
                if _has_sma("[CX3](=O)[O-]"):
                    if base.endswith("酸"):
                        return f"{base}根负离子"
                    try:
                        pm = Chem.RWMol(mol)
                        for a in pm.GetAtoms():
                            if a.GetSymbol() == "O" and a.GetFormalCharge() == -1 and any(
                                n.GetSymbol() == "C" and any(
                                    b.GetBondTypeAsDouble() == 2.0 and b.GetOtherAtom(n).GetSymbol() == "O"
                                    for b in n.GetBonds()
                                )
                                for n in a.GetNeighbors()
                            ):
                                a.SetFormalCharge(0)
                                a.SetNumExplicitHs(a.GetNumExplicitHs() + 1)
                        pm_mol = pm.GetMol()
                        Chem.SanitizeMol(pm_mol)
                        acid_name = name_organic_zh(pm_mol, rdMolDescriptors.CalcMolFormula(pm_mol), _bare_ion=False)
                        if acid_name and acid_name.endswith("酸"):
                            return f"{acid_name}根负离子"
                    except Exception:
                        pass
                    return f"{base}羧酸根负离子"
                if _has_sma("[c][O-]"):
                    if base == "羟基苯":
                        return "苯酚氧负离子"
                    return f"{base}氧负离子" if base.endswith("酚") else f"{base}酚氧负离子"
                if _has_sma("[CX4][O-]"):
                    return f"{base[:-1]}氧负离子" if base.endswith("醇") else f"{base}氧负离子"
                if _has_sma("[NX4+]"):
                    if base == "氨基苯":
                        return "苯胺正离子"
                    if "胺" in base or "氨" in base:
                        return f"{base}正离子"
                    return f"{base}铵正离子"
                if _has_sma("[PX4+]"):
                    if "鏻" not in base:
                        return f"{base}鏻正离子"
                if _has_sma("[#6+]"):
                    if "正离子" not in base:
                        return f"{base}碳正离子"
                if _has_sma("[#6-;!$([C-]#[N+]);!$([C-]#N)]"):
                    if "负离子" not in base:
                        return f"{base}碳负离子"
                if net_q > 0 and not any(k in base for k in ("正离子", "鎓", "盐")):
                    return f"{base}正离子"
                if net_q < 0 and not any(k in base for k in ("负离子", "根", "盐")):
                    return f"{base}负离子"
                return base

    # 3. 取代苯环系统命名（如 4-甲氧基苯甲酰氯、3,5-二氯苯甲酰氯）
    try:
        if mol.GetNumAtoms() >= 6 and mol.GetNumAtoms() <= 30:
            benz_name = _name_substituted_benzene(mol)
            if benz_name:
                return benz_name
    except Exception:
        pass

    # 4. 脂肪/脂环/常见官能团系统命名
    try:
        sys_name = _name_aliphatic_and_common_zh(mol)
        if sys_name:
            return sys_name
    except Exception:
        pass

    # 4.5. 通用环母体 + 环外侧链拆分命名（杜绝 '芳基环十一胺' 等伪命名）
    try:
        ring_sc_name = _name_ring_plus_sidechain_zh(mol)
        if ring_sc_name:
            return ring_sc_name
    except Exception:
        pass

    # 5. 通用系统中文有机命名（覆盖离子盐、稠芳环/杂芳环、多环/桥环/笼状骨架、卤代多环酮等）
    try:
        gen_name = _name_systematic_chinese_zh(mol)
        if gen_name:
            return gen_name
    except Exception:
        pass

    # 6. 无占位符结构兜底
    return infer_functional_name_zh(mol, formula)


def infer_functional_name_zh(mol, formula):
    checks = [
        ("[CX3](=O)Cl", "取代酰氯"),
        ("[CX3](=O)O[CX3](=O)", "羧酸酐"),
        ("[CX3](=O)[OX2H1]", "有机羧酸"),
        ("[CX3](=O)[O-]", "羧酸盐"),
        ("[CX3](=O)O[#6]", "羧酸酯"),
        ("[CX3](=O)[NX3]", "有机酰胺"),
        ("[CX2]#N", "有机腈"),
        ("[#6][OX2][N+](=O)[O-]", "硝酸酯"),
        ("[c][N+](=O)[O-]", "硝基芳烃"),
        ("[CX3H1]=O", "有机醛"),
        ("[#6][CX3](=O)[#6]", "有机酮"),
        ("[CX3]=[NX2][OX2H1]", "有机肟"),
        ("[CX3]=[NX2][NX3]", "有机腙"),
        ("[CX3]=[NX2][#6]", "亚胺"),
        ("[OX2]1[#6][#6]1", "环氧化物"),
        ("[c][OX2H1]", "芳酚"),
        ("[CX4][OX2H1]", "脂肪醇"),
        ("[c][NX3;H2,H1]", "芳香胺"),
        ("[#6][OX2][#6]", "有机醚"),
        ("[c]-[c]", "联芳烃"),
        ("[#6][Mg][Br,Cl,I]", "格氏试剂"),
        ("[#6;R]([Li])([SX2;R])[SX2;R]", "2-锂代缩硫醛"),
        ("[#6;R]([SX2;R])[SX2;R]", "缩硫醛/缩硫酮"),
        ("[#6][BX3]", "有机硼烷"),
        ("[#6][N+]#[C-]", "异腈"),
        ("[C]1(Cl)(Cl)[#6][#6]1", "1,1-二氯环丙烷类"),
        ("[C]1(Br)(Br)[#6][#6]1", "1,1-二溴环丙烷类"),
        ("[#6]1[#6][#6]1", "环丙烷类"),
        ("c1ccc2cccc-2cc1", "薁类芳烃"),
        ("[#6][NH1][CH1]=[#6][#6]=[#6][CH1]=[C]2[#6]=[#6][#6]=[#6]2", "Ziegler-Hafner 富烯多烯胺"),
        ("[n+]([#6])1ccccc1", "N-烷基吡啶鎓盐"),
        ("[CX3]=[CX3][O-]", "烯醇盐"),
        ("[#6-;!$([C-]#[N+]);!$([C-]#N)]", "碳负离子盐"),
        ("[c][SX4](=O)(=O)[OX2H1]", "芳基磺酸"),
        ("[#6]=[CX2]=[#6]", "丙二烯类"),
        ("[#6]=[#6]", "不饱和烯烃"),
        ("[#6]#[#6]", "不饱和炔烃"),
    ]
    for sma, label in checks:
        pat = Chem.MolFromSmarts(sma)
        if pat is not None and mol.HasSubstructMatch(pat):
            return label
    return f"环状烃 {formula}" if int(rdMolDescriptors.CalcNumRings(mol)) > 0 else f"链烃 {formula}"


def compute_compound_info(smiles, name_zh=None):
    mol = Chem.MolFromSmiles(smiles)
    if mol is None:
        return None
    can = Chem.MolToSmiles(mol, canonical=True)
    formula = rdMolDescriptors.CalcMolFormula(mol)
    mw = round(float(Descriptors.MolWt(mol)), 2)
    logp = round(float(Descriptors.MolLogP(mol)), 2)
    tpsa = float(Descriptors.TPSA(mol))
    hbd = int(rdMolDescriptors.CalcNumHBD(mol))
    hba = int(rdMolDescriptors.CalcNumHBA(mol))
    arom = sum(1 for a in mol.GetAtoms() if a.GetIsAromatic())
    heavy = mol.GetNumHeavyAtoms()
    n_f = sum(1 for a in mol.GetAtoms() if a.GetSymbol() == "F")
    n_cl = sum(1 for a in mol.GetAtoms() if a.GetSymbol() == "Cl")
    n_br = sum(1 for a in mol.GetAtoms() if a.GetSymbol() == "Br")
    n_i = sum(1 for a in mol.GetAtoms() if a.GetSymbol() == "I")
    halogens = n_f + n_cl + n_br + n_i
    n_rings = int(rdMolDescriptors.CalcNumRings(mol))
    has_metal = any(a.GetSymbol() in ("Na", "K", "Li", "Mg", "Cu", "Fe", "Pd", "Zn",
                                      "Ca", "Ba", "Al", "Ag", "Mn", "Sn", "Pt", "Cr", "Co", "Ni")
                    for a in mol.GetAtoms())
    has_charge = any(a.GetFormalCharge() != 0 for a in mol.GetAtoms())
    is_ionic_salt = ("." in can and "+" in can and "-")
    has_carbon = any(a.GetSymbol() == "C" for a in mol.GetAtoms())
    has_nitro = mol.HasSubstructMatch(Chem.MolFromSmarts("[N+](=O)[O-]"))
    has_azo = mol.HasSubstructMatch(Chem.MolFromSmarts("cN=Nc"))
    has_azulene = mol.HasSubstructMatch(Chem.MolFromSmarts("c1ccc2cccc-2cc1"))
    has_fulvene_amine = mol.HasSubstructMatch(Chem.MolFromSmarts("[#6][NH1][CH1]=[#6][#6]=[#6][CH1]=[C]2[#6]=[#6][#6]=[#6]2"))

    density = round(max(0.62, min(2.25, 0.76 + 0.004 * tpsa + 0.022 * arom + 0.16 * halogens + (0.45 if has_metal else 0.0))), 2)

    if is_ionic_salt or (has_metal and has_charge):
        if not has_carbon:
            bp_k = 1050.0
            mp_k = 620.0
            density = max(density, 1.85)
        elif has_metal:
            bp_k = 780.0
            mp_k = 520.0
            density = max(density, 1.30)
        else:
            bp_k = 660.0
            mp_k = 430.0
            density = max(density, 1.18)
    else:
        hal_bp = 2.0 * n_f + 22.0 * n_cl + 40.0 * n_br + 60.0 * n_i
        bp_k = 215.0 + 19.5 * math.pow(max(1, heavy), 0.72) + 28.0 * hbd + 0.55 * tpsa + 4.2 * arom + hal_bp + 12.0 * min(n_rings, 3)
        bp_k = round(max(195.0, min(720.0, bp_k)), 1)
        mp_k = round(max(130.0, min(bp_k - 22.0, 150.0 + 10.5 * heavy + 20.0 * hbd + 7.5 * arom)), 1)

    if has_azulene:
        color_rgb = 0x1642B8
    elif has_fulvene_amine:
        color_rgb = 0xC83A2B
    elif has_azo:
        color_rgb = 0xF57C20
    elif has_nitro:
        color_rgb = 0xF5E06B
    elif halogens > 0 and arom >= 6:
        color_rgb = 0xEFE6CC
    elif has_metal or mp_k > 305.0:
        color_rgb = 0xF2F5F8
    elif arom >= 12:
        color_rgb = 0xF5F3E6
    else:
        color_rgb = 0xDDEEFF

    if can == "C=C=C":
        bp_k = 238.8
        mp_k = 136.9
        if not name_zh:
            name_zh = "丙二烯 (Allene)"

    return {
        "smiles": can,
        "name_zh": name_zh if name_zh else name_organic_zh(mol, formula),
        "formula": formula,
        "molar_mass": mw,
        "bp_k": bp_k,
        "mp_k": mp_k,
        "density": density,
        "logp": logp,
        "pka": None,
        "color_rgb": color_rgb,
        "graph_2d": build_graph_2d(mol),
    }


# ==================== 全套精确配平通用有机合成 SMARTS 模板（九大反应机理） ====================
# 字段: (name, smarts, co_reagents_dict, byproducts_dict, catalyst, water_sensitive,
#        min_temp_k, max_temp_k, base_rate, yield_ratio, enthalpy_kj, releases_gas[, opts])
# opts 支持: sub_coeff (主底物化学计量系数，默认 1.0), salt_ok (允许含 "." 离子盐底物), allow_self (允许双分子自身反应)
RAW_TEMPLATES = [
    # ---- 1. 亲核取代：酰氯 / 酸酐（开链 & 环状）/ 羧酸衍生物 ----
    (
        "通用酰氯氨解成酰胺 (RDKit 推演)",
        "[C:1](=[O:2])Cl.[N;H2,H1;!$(NC=O):3]>>[C:1](=[O:2])[N:3]",
        {}, {"Cl": 1.0}, None, True, 268.15, 390.15, 0.11, 0.95, -65.0, True,
    ),
    (
        "通用酰氯醇解/酚解成酯 (RDKit 推演)",
        "[C:1](=[O:2])Cl.[O;H1;!$(OC=O):3][#6:4]>>[C:1](=[O:2])[O:3][#6:4]",
        {}, {"Cl": 1.0}, None, True, 273.15, 390.15, 0.09, 0.94, -55.0, True,
    ),
    (
        "通用环状酸酐开环氨解制半酰胺 (RDKit 推演)",
        "([C;R:1](=[O:2])[O;R:5][C;R:6](=[O:7])).[N;H2,H1;!$(NC=O):3]>>([C:1](=[O:2])[N:3].[C:6](=[O:7])[O:5])",
        {}, {}, None, True, 273.15, 400.15, 0.085, 0.93, -52.0, False,
    ),
    (
        "通用环状酸酐开环醇解制半酯 (RDKit 推演)",
        "([C;R:1](=[O:2])[O;R:5][C;R:6](=[O:7])).[O;H1;!$(OC=O):3][#6:4]>>([C:1](=[O:2])[O:3][#6:4].[C:6](=[O:7])[O:5])",
        {}, {}, "acid:acylation", True, 293.15, 415.15, 0.068, 0.91, -40.0, False,
    ),
    (
        "通用开链酸酐氨解成酰胺 (RDKit 推演)",
        "[C;!R:1](=[O:2])[O;!R:5][C;!R:6](=[O:7]).[N;H2,H1;!$(NC=O):3]>>[C:1](=[O:2])[N:3].[C:6](=[O:7])[O:5]",
        {}, {}, None, True, 283.15, 400.15, 0.08, 0.92, -48.0, False,
    ),
    (
        "通用开链酸酐醇解/酚解成酯 (RDKit 推演)",
        "[C;!R:1](=[O:2])[O;!R:5][C;!R:6](=[O:7]).[O;H1;!$(OC=O):3][#6:4]>>[C:1](=[O:2])[O:3][#6:4].[C:6](=[O:7])[O:5]",
        {}, {}, "acid:acylation", True, 303.15, 415.15, 0.065, 0.90, -36.0, False,
    ),
    (
        "通用羧酸 SOCl2 酰氯化 (RDKit 推演)",
        "[C:1](=[O:2])[OH]>>[C:1](=[O:2])Cl",
        {"O=S(Cl)Cl": 1.0}, {"O=S=O": 1.0, "Cl": 1.0}, None, True, 313.15, 400.15, 0.06, 0.90, -28.0, True,
    ),
    (
        "通用 Fischer 酯化反应 (RDKit 推演)",
        "[C:1](=[O:2])[OH].[O;H1;!$(OC=O):3][CX4:4]>>[C:1](=[O:2])[O:3][C:4]",
        {}, {"O": 1.0}, "acid:fischer_esterification", False, 333.15, 430.15, 0.032, 0.85, -15.0, False,
    ),
    (
        "通用酯碱催化皂化水解 (RDKit 推演)",
        "[C;!$(C(N)=O);!$(C(O)(O)=O):1](=[O:2])[O:3][#6;!$(C=O):4]>>[C:1](=[O:2])[O-].[O:3][#6:4]",
        {"[Na+].[OH-]": 1.0}, {}, None, False, 333.15, 430.15, 0.045, 0.92, -32.0, False,
    ),
    (
        "通用酯 KOH 碱催化皂化水解 (RDKit 推演)",
        "[C;!$(C(N)=O);!$(C(O)(O)=O):1](=[O:2])[O:3][#6;!$(C=O):4]>>[C:1](=[O:2])[O-].[O:3][#6:4]",
        {"[K+].[OH-]": 1.0}, {}, None, False, 333.15, 430.15, 0.045, 0.92, -32.0, False,
    ),
    (
        "通用酯酸催化水解 (RDKit 推演)",
        "[C;!$(C(N)=O);!$(C(O)(O)=O):1](=[O:2])[O:3][#6;!$(C=O):4]>>[C:1](=[O:2])O.[O:3][#6:4]",
        {"O": 1.0}, {}, "acid:hydrolysis", False, 353.15, 430.15, 0.018, 0.84, -10.0, False,
    ),
    (
        "通用酰胺酸催化水解 (RDKit 推演)",
        "[C:1](=[O:2])[N;H2,H1:3]>>[C:1](=[O:2])O.[N:3]",
        {"O": 1.0}, {}, "acid:hydrolysis", False, 363.15, 450.15, 0.03, 0.86, -16.0, False,
    ),
    (
        "通用羧酸与 NaOH 中和成盐 (RDKit 推演)",
        "[C:1](=[O:2])[OH]>>[C:1](=[O:2])[O-]",
        {"[Na+].[OH-]": 1.0}, {"O": 1.0}, None, False, 273.15, 390.15, 0.14, 0.98, -52.0, False,
    ),
    (
        "通用羧酸与 KOH 中和成盐 (RDKit 推演)",
        "[C:1](=[O:2])[OH]>>[C:1](=[O:2])[O-]",
        {"[K+].[OH-]": 1.0}, {"O": 1.0}, None, False, 273.15, 390.15, 0.14, 0.98, -52.0, False,
    ),
    (
        "通用羧酸与 NaHCO3 中和成盐 (RDKit 推演)",
        "[C:1](=[O:2])[OH]>>[C:1](=[O:2])[O-]",
        {"O=C([O-])O.[Na+]": 1.0}, {"O": 1.0, "O=C=O": 1.0}, None, False, 273.15, 390.15, 0.12, 0.97, 12.0, True,
    ),
    (
        "通用羧酸钠盐酸化析出游离酸 (RDKit 推演)",
        "([#6:1][C:2](=[O:3])[O-:4].[Na+])>>[#6:1][C:2](=[O:3])[O+0H1:4]",
        {"Cl": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 253.15, 390.15, 0.16, 0.97, -38.0, False,
        {"salt_ok": True},
    ),
    (
        "通用羧酸钾盐酸化析出游离酸 (RDKit 推演)",
        "([#6:1][C:2](=[O:3])[O-:4].[K+])>>[#6:1][C:2](=[O:3])[O+0H1:4]",
        {"Cl": 1.0}, {"[Cl-].[K+]": 1.0}, None, False, 253.15, 390.15, 0.16, 0.97, -38.0, False,
        {"salt_ok": True},
    ),
    (
        "通用羧酸锂盐酸化析出游离酸 (RDKit 推演)",
        "([#6:1][C:2](=[O:3])[O-:4].[Li+])>>[#6:1][C:2](=[O:3])[O+0H1:4]",
        {"Cl": 1.0}, {"[Cl-].[Li+]": 1.0}, None, False, 253.15, 390.15, 0.16, 0.97, -38.0, False,
        {"salt_ok": True},
    ),
    (
        "通用酚类 Reimer-Tiemann 邻位甲酰化 (CHCl3/NaOH / RDKit 推演)",
        "[c:1]([OH1])[cH1:2]>>[c:1](O)[c:2]C=O",
        {"ClC(Cl)Cl": 1.0, "[Na+].[OH-]": 3.0}, {"[Cl-].[Na+]": 3.0, "O": 2.0},
        None, False, 333.15, 378.15, 0.048, 0.82, -120.0, False,
    ),
    (
        "通用酚与 NaOH 成酚钠盐 (RDKit 推演)",
        "[c:1][OH]>>[c:1][O-]",
        {"[Na+].[OH-]": 1.0}, {"O": 1.0}, None, False, 273.15, 390.15, 0.12, 0.96, -38.0, False,
    ),
    (
        "通用金属钠醇盐遇水水解制醇 (R-ONa + H2O / RDKit 推演)",
        "([CX4:1][O-;!$([O-]C=O):2].[Na+])>>[C:1][O+0H1:2]",
        {"O": 1.0}, {"[Na+].[OH-]": 1.0}, None, False, 253.15, 363.15, 0.16, 0.97, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用金属钾醇盐遇水水解制醇 (R-OK + H2O / RDKit 推演)",
        "([CX4:1][O-;!$([O-]C=O):2].[K+])>>[C:1][O+0H1:2]",
        {"O": 1.0}, {"[K+].[OH-]": 1.0}, None, False, 253.15, 363.15, 0.16, 0.97, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用金属锂醇盐遇水水解制醇 (R-OLi + H2O / RDKit 推演)",
        "([CX4:1][O-;!$([O-]C=O):2].[Li+])>>[C:1][O+0H1:2]",
        {"O": 1.0}, {"[Li+].[OH-]": 1.0}, None, False, 253.15, 363.15, 0.16, 0.97, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用烷氧基卤化镁水解制醇 (ROMgBr + H2O / RDKit 推演)",
        "[#6:1][O:2][Mg][Br]>>[#6:1][O+0H1:2]",
        {"O": 1.0}, {"[Br-].[Mg+2].[OH-]": 1.0}, None, False, 253.15, 363.15, 0.16, 0.97, -42.0, False,
    ),

    # ---- 2. 亲核取代 SN2 / SNAr / 消除 / 醚 / 卤代（Cl/Br/I 全卤素 + Na/K/Li 全反离子精确配平） ----
    (
        "通用 Williamson 合成醚 (Na 醇盐 + R-Cl / RDKit 推演)",
        "([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].[Na+]).[CX4;H1,H2,H3:3]Cl>>[#6:1][O+0:2][C:3]",
        {}, {"[Cl-].[Na+]": 1.0}, None, False, 323.15, 420.15, 0.052, 0.88, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用 Williamson 合成醚 (Na 醇盐 + R-Br / RDKit 推演)",
        "([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].[Na+]).[CX4;H1,H2,H3:3]Br>>[#6:1][O+0:2][C:3]",
        {}, {"[Br-].[Na+]": 1.0}, None, False, 323.15, 420.15, 0.056, 0.90, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用 Williamson 合成醚 (Na 醇盐 + R-I / RDKit 推演)",
        "([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].[Na+]).[CX4;H1,H2,H3:3]I>>[#6:1][O+0:2][C:3]",
        {}, {"[I-].[Na+]": 1.0}, None, False, 313.15, 410.15, 0.060, 0.91, -38.0, False,
        {"salt_ok": True},
    ),
    (
        "通用 Williamson 合成醚 (K 醇盐 + R-Br / RDKit 推演)",
        "([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].[K+]).[CX4;H1,H2,H3:3]Br>>[#6:1][O+0:2][C:3]",
        {}, {"[Br-].[K+]": 1.0}, None, False, 323.15, 420.15, 0.056, 0.90, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用 Williamson 合成醚 (K 醇盐 + R-I / RDKit 推演)",
        "([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].[K+]).[CX4;H1,H2,H3:3]I>>[#6:1][O+0:2][C:3]",
        {}, {"[I-].[K+]": 1.0}, None, False, 313.15, 410.15, 0.060, 0.91, -38.0, False,
        {"salt_ok": True},
    ),
    (
        "通用 Williamson 合成醚 (Li 醇盐 + R-Br / RDKit 推演)",
        "([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].[Li+]).[CX4;H1,H2,H3:3]Br>>[#6:1][O+0:2][C:3]",
        {}, {"[Br-].[Li+]": 1.0}, None, False, 323.15, 420.15, 0.055, 0.89, -36.0, False,
        {"salt_ok": True},
    ),
    (
        "通用卤代烷 Kolbe 氰化增碳 (R-Cl / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Cl>>[C:1]C#N",
        {"[C-]#N.[Na+]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 323.15, 430.15, 0.050, 0.86, -38.0, False,
    ),
    (
        "通用卤代烷 Kolbe 氰化增碳 (R-Br / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Br>>[C:1]C#N",
        {"[C-]#N.[Na+]": 1.0}, {"[Br-].[Na+]": 1.0}, None, False, 323.15, 430.15, 0.056, 0.89, -38.0, False,
    ),
    (
        "通用卤代烷 Kolbe 氰化增碳 (R-I / RDKit 推演)",
        "[CX4;H1,H2,H3:1]I>>[C:1]C#N",
        {"[C-]#N.[Na+]": 1.0}, {"[I-].[Na+]": 1.0}, None, False, 313.15, 420.15, 0.060, 0.90, -40.0, False,
    ),
    (
        "通用卤代烷 SN2 水解成醇 (R-Cl / RDKit 推演)",
        "[CX4;H1,H2,H3;!$(C-C(=O)[#6]):1]Cl>>[C:1]O",
        {"[Na+].[OH-]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 323.15, 405.15, 0.048, 0.84, -26.0, False,
    ),
    (
        "通用卤代烷 SN2 水解成醇 (R-Br / RDKit 推演)",
        "[CX4;H1,H2,H3;!$(C-C(=O)[#6]):1]Br>>[C:1]O",
        {"[Na+].[OH-]": 1.0}, {"[Br-].[Na+]": 1.0}, None, False, 323.15, 405.15, 0.052, 0.86, -26.0, False,
    ),
    (
        "通用卤代烷 SN2 水解成醇 (R-I / RDKit 推演)",
        "[CX4;H1,H2,H3;!$(C-C(=O)[#6]):1]I>>[C:1]O",
        {"[Na+].[OH-]": 1.0}, {"[I-].[Na+]": 1.0}, None, False, 313.15, 400.15, 0.056, 0.87, -28.0, False,
    ),
    (
        "通用卤代烷亲核叠氮化 (R-Cl / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Cl>>[C:1]N=[N+]=[N-]",
        {"[N-]=[N+]=[N-].[Na+]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 303.15, 368.15, 0.056, 0.90, -30.0, False,
    ),
    (
        "通用卤代烷亲核叠氮化 (R-Br / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Br>>[C:1]N=[N+]=[N-]",
        {"[N-]=[N+]=[N-].[Na+]": 1.0}, {"[Br-].[Na+]": 1.0}, None, False, 303.15, 368.15, 0.062, 0.93, -30.0, False,
    ),
    (
        "通用卤代烷亲核叠氮化 (R-I / RDKit 推演)",
        "[CX4;H1,H2,H3:1]I>>[C:1]N=[N+]=[N-]",
        {"[N-]=[N+]=[N-].[Na+]": 1.0}, {"[I-].[Na+]": 1.0}, None, False, 293.15, 363.15, 0.066, 0.94, -32.0, False,
    ),
    (
        "通用卤代烷 Finkelstein 碘代交换 (R-Cl / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Cl>>[C:1]I",
        {"[I-].[Na+]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 313.15, 365.15, 0.056, 0.90, -10.0, False,
    ),
    (
        "通用卤代烷 Finkelstein 碘代交换 (R-Br / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Br>>[C:1]I",
        {"[I-].[Na+]": 1.0}, {"[Br-].[Na+]": 1.0}, None, False, 313.15, 365.15, 0.060, 0.92, -10.0, False,
    ),
    (
        "通用卤代烷 Michaelis-Arbuzov 制膦酸二乙酯 (R-Cl / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Cl>>[C:1]P(=O)(OCC)OCC",
        {"CCOP(OCC)OCC": 1.0}, {"CCCl": 1.0}, None, True, 353.15, 443.15, 0.054, 0.90, -82.0, False,
    ),
    (
        "通用卤代烷 Michaelis-Arbuzov 制膦酸二乙酯 (R-Br / RDKit 推演)",
        "[CX4;H1,H2,H3:1]Br>>[C:1]P(=O)(OCC)OCC",
        {"CCOP(OCC)OCC": 1.0}, {"CCBr": 1.0}, None, True, 353.15, 443.15, 0.058, 0.91, -84.0, False,
    ),
    (
        "通用叔卤代烷乙醇钠 E2 消除制烯烃 (3° R-Cl / NaOEt / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2]Cl>>[C:1]=[C:2]",
        {"CC[O-].[Na+]": 1.0}, {"CCO": 1.0, "[Cl-].[Na+]": 1.0}, None, True, 293.15, 383.15, 0.068, 0.92, -48.0, False,
        {"priority": 180, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用叔卤代烷乙醇钠 E2 消除制烯烃 (3° R-Br / NaOEt / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2]Br>>[C:1]=[C:2]",
        {"CC[O-].[Na+]": 1.0}, {"CCO": 1.0, "[Br-].[Na+]": 1.0}, None, True, 293.15, 383.15, 0.072, 0.93, -50.0, False,
        {"priority": 180, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用叔卤代烷乙醇钠 E2 消除制烯烃 (3° R-I / NaOEt / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2]I>>[C:1]=[C:2]",
        {"CC[O-].[Na+]": 1.0}, {"CCO": 1.0, "[I-].[Na+]": 1.0}, None, True, 288.15, 378.15, 0.074, 0.94, -52.0, False,
        {"priority": 180, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用叔卤代烷甲醇钠 E2 消除制烯烃 (3° R-Cl / NaOMe / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2]Cl>>[C:1]=[C:2]",
        {"C[O-].[Na+]": 1.0}, {"CO": 1.0, "[Cl-].[Na+]": 1.0}, None, True, 293.15, 383.15, 0.068, 0.92, -48.0, False,
        {"priority": 180, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用叔卤代烷甲醇钠 E2 消除制烯烃 (3° R-Br / NaOMe / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2]Br>>[C:1]=[C:2]",
        {"C[O-].[Na+]": 1.0}, {"CO": 1.0, "[Br-].[Na+]": 1.0}, None, True, 293.15, 383.15, 0.072, 0.93, -50.0, False,
        {"priority": 180, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用叔卤代烷甲醇钠 E2 消除制烯烃 (3° R-I / NaOMe / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2]I>>[C:1]=[C:2]",
        {"C[O-].[Na+]": 1.0}, {"CO": 1.0, "[I-].[Na+]": 1.0}, None, True, 288.15, 378.15, 0.074, 0.94, -52.0, False,
        {"priority": 180, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用卤代烷高温 E2 消除成烯 (R-Cl / KOH / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]Cl>>[C:1]=[C:2]",
        {"[K+].[OH-]": 1.0}, {"O": 1.0, "[Cl-].[K+]": 1.0}, None, False, 363.15, 460.15, 0.048, 0.83, -32.0, False,
        {"regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用卤代烷高温 E2 消除成烯 (R-Br / KOH / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]Br>>[C:1]=[C:2]",
        {"[K+].[OH-]": 1.0}, {"O": 1.0, "[Br-].[K+]": 1.0}, None, False, 363.15, 460.15, 0.052, 0.85, -34.0, False,
        {"regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用卤代烷高温 E2 消除成烯 (R-I / KOH / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]I>>[C:1]=[C:2]",
        {"[K+].[OH-]": 1.0}, {"O": 1.0, "[I-].[K+]": 1.0}, None, False, 353.15, 450.15, 0.056, 0.86, -36.0, False,
        {"regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用卤代烃叔丁醇钾 E2 消除制烯烃 (R-Cl / KOtBu / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]Cl>>[C:1]=[C:2]",
        {"CC(C)(C)[O-].[K+]": 1.0}, {"CC(C)(C)O": 1.0, "[Cl-].[K+]": 1.0}, None, True, 293.15, 383.15, 0.060, 0.89, -50.0, False,
        {"regio": ("hofmann_e2", 1)},
    ),
    (
        "通用卤代烃叔丁醇钾 E2 消除制烯烃 (R-Br / KOtBu / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]Br>>[C:1]=[C:2]",
        {"CC(C)(C)[O-].[K+]": 1.0}, {"CC(C)(C)O": 1.0, "[Br-].[K+]": 1.0}, None, True, 293.15, 383.15, 0.064, 0.91, -52.0, False,
        {"regio": ("hofmann_e2", 1)},
    ),
    (
        "通用卤代烃叔丁醇钾 E2 消除制烯烃 (R-I / KOtBu / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]I>>[C:1]=[C:2]",
        {"CC(C)(C)[O-].[K+]": 1.0}, {"CC(C)(C)O": 1.0, "[I-].[K+]": 1.0}, None, True, 288.15, 378.15, 0.066, 0.92, -54.0, False,
        {"regio": ("hofmann_e2", 1)},
    ),
    (
        "通用卤代烃 DBU 非亲核强碱消除制烯烃 (R-Cl / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]Cl>>[C:1]=[C:2]",
        {"C1CCC2=NCCCN2CC1": 1.0}, {"C1CCC2=[NH+]CCCN2CC1.[Cl-]": 1.0}, None, True, 303.15, 393.15, 0.054, 0.88, -44.0, False,
        {"regio": ("hofmann_e2", 1)},
    ),
    (
        "通用卤代烃 DBU 非亲核强碱消除制烯烃 (R-Br / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;!r3:2]Br>>[C:1]=[C:2]",
        {"C1CCC2=NCCCN2CC1": 1.0}, {"C1CCC2=[NH+]CCCN2CC1.[Br-]": 1.0}, None, True, 303.15, 393.15, 0.058, 0.90, -46.0, False,
        {"regio": ("hofmann_e2", 1)},
    ),
    (
        "通用 SNAr 缺电子芳卤羟基化制硝基酚 (Cl / RDKit 推演)",
        "[c:1](Cl)[c:2][c:3][c:4]([N+](=O)[O-])>>[c:1](O)[c:2][c:3][c:4]([N+](=O)[O-])",
        {"[Na+].[OH-]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 343.15, 453.15, 0.052, 0.90, -64.0, False,
    ),
    (
        "通用 SNAr 缺电子芳卤邻位羟基化 (Cl / RDKit 推演)",
        "[c:1](Cl)[c:2]([N+](=O)[O-])>>[c:1](O)[c:2]([N+](=O)[O-])",
        {"[Na+].[OH-]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 343.15, 453.15, 0.052, 0.90, -64.0, False,
    ),
    (
        "通用 SNAr 缺电子芳卤醇钠取代成芳醚 (Cl / RDKit 推演)",
        "[c:1](Cl)[c:2][c:3][c:4]([N+](=O)[O-]).([#6:5][O-:6].[Na+])>>[c:1]([O+0:6][#6:5])[c:2][c:3][c:4]([N+](=O)[O-])",
        {}, {"[Cl-].[Na+]": 1.0}, None, False, 323.15, 433.15, 0.058, 0.92, -62.0, False,
        {"salt_ok": True},
    ),
    (
        "通用 SNAr 缺电子芳卤胺解制芳胺 (Cl / RDKit 推演)",
        "[c:1](Cl)[c:2][c:3][c:4]([N+](=O)[O-]).[N;H2,H1;!$(NC=O):5]>>[c:1]([N:5])[c:2][c:3][c:4]([N+](=O)[O-])",
        {}, {"Cl": 1.0}, None, False, 323.15, 443.15, 0.056, 0.91, -58.0, True,
    ),
    (
        "通用 SNAr 缺电子芳卤邻位胺解制芳胺 (Cl / RDKit 推演)",
        "[c:1](Cl)[c:2]([N+](=O)[O-]).[N;H2,H1;!$(NC=O):5]>>[c:1]([N:5])[c:2]([N+](=O)[O-])",
        {}, {"Cl": 1.0}, None, False, 323.15, 443.15, 0.056, 0.91, -58.0, True,
    ),
    (
        "通用醇与 HBr 亲核溴代 (RDKit 推演)",
        "[CX4:1][OH]>>[C:1]Br",
        {"Br": 1.0}, {"O": 1.0}, None, False, 323.15, 410.15, 0.055, 0.88, -22.0, False,
    ),
    (
        "通用醇与 SOCl2 氯代 (RDKit 推演)",
        "[CX4:1][OH]>>[C:1]Cl",
        {"O=S(Cl)Cl": 1.0}, {"O=S=O": 1.0, "Cl": 1.0}, None, True, 303.15, 390.15, 0.065, 0.91, -30.0, True,
    ),
    (
        "通用醇 PBr3 亲核溴代 (3 ROH + PBr3 / RDKit 推演)",
        "[CX4:1][OH1]>>[C:1]Br",
        {"BrP(Br)Br": 1.0}, {"OP(O)O": 1.0}, None, True, 273.15, 348.15, 0.065, 0.91, -96.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用叔醇酸催化脱水成烯 (3° ROH / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H0;!r3:2][OH1]>>[C:1]=[C:2]",
        {}, {"O": 1.0}, "acid:dehydration", False, 333.15, 480.15, 0.058, 0.88, 28.0, False,
        {"priority": 175, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用仲醇酸催化脱水成烯 (2° ROH / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H1;!r3:2][OH1]>>[C:1]=[C:2]",
        {}, {"O": 1.0}, "acid:dehydration", False, 373.15, 480.15, 0.048, 0.85, 30.0, False,
        {"priority": 165, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用伯醇酸催化脱水成烯 (1° ROH / RDKit 推演)",
        "[CX4;H1,H2,H3:1][CX4;H2;!r3:2][OH1]>>[C:1]=[C:2]",
        {}, {"O": 1.0}, "acid:dehydration", False, 403.15, 480.15, 0.040, 0.82, 32.0, False,
        {"priority": 155, "regio": ("zaitsev_e2", 1)},
    ),
    (
        "通用有机腈酸催化水解成羧酸 (RDKit 推演)",
        "[#6:1]C#N>>[#6:1]C(=O)O",
        {"O": 2.0}, {"N": 1.0}, "acid:hydrolysis", False, 353.15, 445.15, 0.035, 0.86, -24.0, False,
    ),

    # ---- 3. 过渡金属钯/铜/钌催化交叉偶联与复分解 ----
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-Br + NaOH / RDKit 推演)",
        "[c:1]Br.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"[Na+].[OH-]": 1.0}, {"OB(O)O": 1.0, "[Br-].[Na+]": 1.0}, "cat:pd_cross", False, 333.15, 430.15, 0.048, 0.91, -68.0, False,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-I + NaOH / RDKit 推演)",
        "[c:1]I.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"[Na+].[OH-]": 1.0}, {"OB(O)O": 1.0, "[I-].[Na+]": 1.0}, "cat:pd_cross", False, 323.15, 425.15, 0.052, 0.92, -70.0, False,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-Br + KOH / RDKit 推演)",
        "[c:1]Br.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"[K+].[OH-]": 1.0}, {"OB(O)O": 1.0, "[Br-].[K+]": 1.0}, "cat:pd_cross", False, 333.15, 430.15, 0.048, 0.91, -68.0, False,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-I + KOH / RDKit 推演)",
        "[c:1]I.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"[K+].[OH-]": 1.0}, {"OB(O)O": 1.0, "[I-].[K+]": 1.0}, "cat:pd_cross", False, 323.15, 425.15, 0.052, 0.92, -70.0, False,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-Br + K2CO3 / RDKit 推演)",
        "[c:1]Br.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"O=C([O-])[O-].[K+].[K+]": 1.0}, {"O=B[O-].[K+]": 1.0, "[Br-].[K+]": 1.0, "O": 1.0, "O=C=O": 1.0},
        "cat:pd_cross", False, 333.15, 430.15, 0.048, 0.91, -68.0, True,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-I + K2CO3 / RDKit 推演)",
        "[c:1]I.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"O=C([O-])[O-].[K+].[K+]": 1.0}, {"O=B[O-].[K+]": 1.0, "[I-].[K+]": 1.0, "O": 1.0, "O=C=O": 1.0},
        "cat:pd_cross", False, 323.15, 425.15, 0.052, 0.92, -70.0, True,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-Br + Na2CO3 / RDKit 推演)",
        "[c:1]Br.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"O=C([O-])[O-].[Na+].[Na+]": 1.0}, {"O=B[O-].[Na+]": 1.0, "[Br-].[Na+]": 1.0, "O": 1.0, "O=C=O": 1.0},
        "cat:pd_cross", False, 333.15, 430.15, 0.048, 0.90, -68.0, True,
    ),
    (
        "通用 Suzuki-Miyaura 交叉偶联 (Ar-Br + NaHCO3 / RDKit 推演)",
        "[c:1]Br.[c,C&$(C=C):2]B(O)O>>[c:1]-[*:2]",
        {"O=C([O-])O.[Na+]": 1.0}, {"OB(O)O": 1.0, "[Br-].[Na+]": 1.0, "O=C=O": 1.0},
        "cat:pd_cross", False, 333.15, 430.15, 0.045, 0.89, -62.0, True,
    ),
    (
        "通用 Heck 烯基化偶联 (Ar-Br / RDKit 推演)",
        "[c:1]Br.[CH2:2]=[CH:3][#6:4]>>[c:1][CH:2]=[CH:3][#6:4]",
        {}, {"Br": 1.0}, "cat:pd_cross", False, 353.15, 445.15, 0.038, 0.85, -38.0, True,
    ),
    (
        "通用 Heck 烯基化偶联 (Ar-I / RDKit 推演)",
        "[c:1]I.[CH2:2]=[CH:3][#6:4]>>[c:1][CH:2]=[CH:3][#6:4]",
        {}, {"I": 1.0}, "cat:pd_cross", False, 343.15, 440.15, 0.044, 0.88, -40.0, True,
    ),
    (
        "通用 Sonogashira 炔基化偶联 (Ar-Br / RDKit 推演)",
        "[c:1]Br.[CH:2]#[C:3][#6:4]>>[c:1][C:2]#[C:3][#6:4]",
        {}, {"Br": 1.0}, "cat:pd_cross", False, 313.15, 410.15, 0.045, 0.88, -42.0, True,
    ),
    (
        "通用 Sonogashira 炔基化偶联 (Ar-I / RDKit 推演)",
        "[c:1]I.[CH:2]#[C:3][#6:4]>>[c:1][C:2]#[C:3][#6:4]",
        {}, {"I": 1.0}, "cat:pd_cross", False, 303.15, 405.15, 0.050, 0.90, -44.0, True,
    ),
    (
        "通用 Buchwald-Hartwig C-N 胺化偶联 (Ar-Br / RDKit 推演)",
        "[c:1]Br.[N;H2,H1;!$(NC=O):2][#6:3]>>[c:1][N:2][#6:3]",
        {}, {"Br": 1.0}, "cat:pd_cross", True, 353.15, 440.15, 0.04, 0.86, -40.0, True,
    ),
    (
        "通用 Buchwald-Hartwig C-N 胺化偶联 (Ar-I / RDKit 推演)",
        "[c:1]I.[N;H2,H1;!$(NC=O):2][#6:3]>>[c:1][N:2][#6:3]",
        {}, {"I": 1.0}, "cat:pd_cross", True, 343.15, 435.15, 0.045, 0.88, -42.0, True,
    ),
    (
        "通用格氏试剂与芳基溴 Kumada 交叉偶联 (Pd 催化 / RDKit 推演)",
        "[#6:1][Mg][Br].[c:2]Br>>[#6:1][c:2]",
        {}, {"[Br-].[Br-].[Mg+2]": 1.0}, "cat:pd_cross", True, 293.15, 373.15, 0.062, 0.91, -120.0, False,
    ),
    (
        "通用格氏试剂与芳基碘 Kumada 交叉偶联 (Pd 催化 / RDKit 推演)",
        "[#6:1][Mg][Br].[c:2]I>>[#6:1][c:2]",
        {}, {"[Br-].[I-].[Mg+2]": 1.0}, "cat:pd_cross", True, 293.15, 373.15, 0.066, 0.92, -124.0, False,
    ),
    (
        "通用 Negishi 有机锌交叉偶联 (Ar-Br / Pd 催化 / RDKit 推演)",
        "[#6:1][Zn]Br.[c:2]Br>>[#6:1][c:2]",
        {}, {"[Br-].[Br-].[Zn+2]": 1.0}, "cat:pd_cross", True, 288.15, 373.15, 0.062, 0.91, -110.0, False,
    ),
    (
        "通用 Negishi 有机锌交叉偶联 (Ar-I / Pd 催化 / RDKit 推演)",
        "[#6:1][Zn]Br.[c:2]I>>[#6:1][c:2]",
        {}, {"[Br-].[I-].[Zn+2]": 1.0}, "cat:pd_cross", True, 288.15, 373.15, 0.066, 0.92, -112.0, False,
    ),
    (
        "通用芳基碘 Ullmann 铜粉偶联制联芳烃 (RDKit 推演)",
        "[c:1]I.[c:2]I>>[c:1][c:2]",
        {"[Cu]": 2.0}, {"[Cu+].[I-]": 2.0}, None, True, 423.15, 560.15, 0.04, 0.85, -55.0, False,
        {"allow_self": True},
    ),
    (
        "通用 Grubbs II 闭环烯烃复分解制 5 元环烯 (RCM / RDKit 推演)",
        "[CH2:1]=[CH1:2][#6,#7,#8:3][#6,#7,#8:4][#6,#7,#8:7][CH1:5]=[CH2:6]>>[C:2]1=[C:5][*:7][*:4][*:3]1.[C:1]=[C:6]",
        {}, {}, "Grubbs II", True, 293.15, 373.15, 0.060, 0.92, -48.0, True,
    ),
    (
        "通用 Grubbs II 闭环烯烃复分解制 6 元环烯 (RCM / RDKit 推演)",
        "[CH2:1]=[CH1:2][#6,#7,#8:3][#6,#7,#8:4][#6,#7,#8:7][#6,#7,#8:8][CH1:5]=[CH2:6]>>[C:2]1=[C:5][*:8][*:7][*:4][*:3]1.[C:1]=[C:6]",
        {}, {}, "Grubbs II", True, 293.15, 373.15, 0.060, 0.92, -52.0, True,
    ),
    (
        "通用烯丙基乙酸酯 Tsuji-Trost 钯催化胺化 (RDKit 推演)",
        "[CH2,CH1:2]=[CH1:3][CH2:4]OC(=O)C.[N;H2,H1;!$(NC=O):5]>>[C:2]=[C:3][C:4][N:5]",
        {}, {"CC(=O)O": 1.0}, "cat:pd_cross", False, 303.15, 393.15, 0.056, 0.89, -46.0, False,
    ),
    (
        "通用端烯高压氢甲酰化 (Oxo 反应 / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3]C=O",
        {"[C-]#[O+]": 1.0, "[H][H]": 1.0}, {}, "cat:pd", False, 353.15, 443.15, 0.052, 0.88, -118.0, False,
    ),
    (
        "通用端烯 Wacker 钯催化氧化成甲基酮 (RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][C:2](=O)[CH3:3]",
        {"O=O": 0.5}, {}, "cat:pd_cross", False, 313.15, 398.15, 0.054, 0.90, -118.0, False,
    ),
    (
        "通用端炔 Glaser 氧化偶联制 1,3-二炔 (CuCl/O2 / RDKit 推演)",
        "[#6:1][C:2]#[CH1:3].[#6:4][C:5]#[CH1:6]>>[#6:1][C:2]#[C:3][C:6]#[C:5][#6:4]",
        {"O=O": 0.5}, {"O": 1.0}, "CuCl", False, 293.15, 358.15, 0.056, 0.91, -162.0, False,
        {"allow_self": True},
    ),

    # ---- 4. Grignard 格氏试剂全套（无水生成烷氧基卤化镁 / 羧酸镁，无缝对接水解） ----
    (
        "通用芳基/烷基溴制备格氏试剂 (RDKit 推演)",
        "[#6:1][Br:2]>>[#6:1][Mg][Br:2]",
        {"[Mg]": 1.0}, {}, None, True, 293.15, 360.15, 0.055, 0.90, -85.0, False,
    ),
    (
        "通用芳基/烷基氯制备格氏试剂 (RDKit 推演)",
        "[#6:1][Cl:2]>>[#6:1][Mg][Cl:2]",
        {"[Mg]": 1.0}, {}, None, True, 303.15, 370.15, 0.048, 0.86, -78.0, False,
    ),
    (
        "通用格氏试剂与醛加成制烷氧基卤化镁 (RDKit 推演)",
        "[#6:1][Mg][Br:9].[CH1:2](=[O:3])[#6:4]>>[#6:1][CH1:2]([O:3][Mg][Br:9])[#6:4]",
        {}, {}, None, True, 263.15, 340.15, 0.08, 0.90, -78.0, False,
    ),
    (
        "通用格氏试剂与酮加成制叔烷氧基卤化镁 (RDKit 推演)",
        "[#6:1][Mg][Br:9].[#6:4][C:2](=[O:3])[#6:5]>>[#6:1][C:2]([O:3][Mg][Br:9])([#6:4])[#6:5]",
        {}, {}, None, True, 263.15, 340.15, 0.07, 0.87, -72.0, False,
    ),
    (
        "通用格氏试剂羧化合成羧酸镁盐 (RDKit 推演)",
        "[#6:1][Mg][Br:9]>>[#6:1]C(=O)O[Mg][Br:9]",
        {"O=C=O": 1.0}, {}, None, True, 188.15, 330.15, 0.07, 0.88, -68.0, False,
    ),
    (
        "通用格氏试剂与三溴化磷合成叔膦配体 (3 RMgBr + PBr3 / RDKit 推演)",
        "[#6:1][Mg]Br>>[#6:1]P([#6:1])[#6:1]",
        {"BrP(Br)Br": 1.0}, {"[Br-].[Br-].[Mg+2]": 3.0}, None, True, 195.15, 323.15, 0.070, 0.92, -330.0, False,
        {"sub_coeff": 3.0, "prod_coeff": 1.0},
    ),

    # ---- 5. 周环反应：Diels-Alder（含杂芳/自聚）/ Claisen / Cope / Nazarov / [2+2] 光环加成 ----
    (
        "通用 Diels-Alder [4+2] 环加成 (RDKit 推演)",
        "[C:1]=[C:2]-[C:3]=[C:4].[C:5]=[C:6]>>[C:1]1[C:2]=[C:3][C:4][C:5][C:6]1",
        {}, {}, None, False, 343.15, 455.15, 0.04, 0.88, -95.0, False,
        {"allow_self": True},
    ),
    (
        "通用开链共轭二烯与缺电子炔烃 Diels-Alder [4+2] 环加成 (RDKit 推演)",
        "[C:1]=[C:2]-[C:3]=[C:4].[C:5]#[C:6]>>[C:1]1[C:2]=[C:3][C:4][C:5]=[C:6]1",
        {}, {}, None, False, 278.15, 430.15, 0.052, 0.90, -104.0, False,
        {"priority": 215},
    ),
    (
        "通用环状共轭二烯与缺电子炔烃 Diels-Alder [4+2] 环加成 (RDKit 推演)",
        "[C;R:1]=[C;R:2]-[C;R:3]=[C;R:4].[C:5]#[C:6]>>[C:1]1[C:2]=[C:3][C:4][C:5]=[C:6]1",
        {}, {}, None, False, 278.15, 430.15, 0.056, 0.91, -108.0, False,
        {"priority": 215},
    ),
    (
        "通用呋喃杂芳双烯 Diels-Alder [4+2] 环加成 (RDKit 推演)",
        "[cH1:1]1[cH1:2][cH1:3][cH1:4][o:5]1.[C:6]=[C:7]>>[C:1]12[C:2]=[C:3][C:4]([O:5]1)[C:7][C:6]2",
        {}, {}, None, False, 293.15, 383.15, 0.045, 0.87, -86.0, False,
    ),
    (
        "通用吡咯杂芳双烯 Diels-Alder [4+2] 环加成 (RDKit 推演)",
        "[cH1:1]1[cH1:2][cH1:3][cH1:4][nH1:5]1.[C:6]=[C:7]>>[C:1]12[C:2]=[C:3][C:4]([NH1:5]1)[C:7][C:6]2",
        {}, {}, None, False, 323.15, 423.15, 0.040, 0.84, -82.0, False,
    ),
    (
        "通用烯丙基芳醚 Claisen [3,3]-σ 热重排 (RDKit 推演)",
        "[c:1]1([O:7][CH2:8][CH1:9]=[CH2:10])[cH1:2][c:3][c:4][c:5][c:6]1>>[c:1]1([OH1:7])[c:2]([CH2:10][CH1:9]=[CH2:8])[c:3][c:4][c:5][c:6]1",
        {}, {}, None, False, 443.15, 533.15, 0.045, 0.89, -68.0, False,
    ),
    (
        "通用 1,5-二烯-3-醇 Oxy-Cope [3,3]-σ 重排 (RDKit 推演)",
        "[CH2:1]=[CH1:2][CH1:3]([OH1:7])[CH2:4][CH1:5]=[CH2:6]>>[O:7]=[CH1:3][CH2:2][CH2:1][CH2:6][CH1:5]=[CH2:4]",
        {}, {}, "base:strong", True, 323.15, 443.15, 0.055, 0.90, -76.0, False,
    ),
    (
        "通用二乙烯基酮 Nazarov 4π 电环化关环 (RDKit 推演)",
        "[CH2:1]=[CH1:2][C:3](=[O:6])[CH1:4]=[CH2:5]>>[C:3]1(=[O:6])[C:2][C:1][C:5]=[C:4]1",
        {}, {}, "acid:general", True, 293.15, 383.15, 0.058, 0.91, -72.0, False,
    ),
    (
        "通用烯酮/烯烃 [2+2] 光化学环加成制环丁烷 (hν / RDKit 推演)",
        "[C:1]=[C:2].[C:3]=[C:4]>>[C:1]1[C:2][C:4][C:3]1",
        {}, {}, "cat:uv_strict", False, 273.15, 343.15, 0.052, 0.86, -84.0, False,
    ),

    # ---- 6. 烯烃 / 炔烃亲电加成（端烯 + 内烯/环烯 + 卤醇 + 臭氧化 + 羟汞化 + 内炔水合） ----
    (
        "通用烯烃催化加氢 (RDKit 推演)",
        "[C:1]=[C:2]>>[C:1]-[C:2]",
        {"[H][H]": 1.0}, {}, "cat:pd", False, 283.15, 390.15, 0.08, 0.96, -118.0, False,
    ),
    (
        "通用炔烃完全催化加氢 (RDKit 推演)",
        "[C:1]#[C:2]>>[C:1]-[C:2]",
        {"[H][H]": 2.0}, {}, "cat:pd", False, 283.15, 390.15, 0.075, 0.95, -240.0, False,
    ),
    (
        "通用烯烃溴水亲电加成制邻溴醇 (RDKit 推演)",
        "[C:1]=[C:2]>>[C:1](O)[C:2]Br",
        {"BrBr": 1.0, "O": 1.0}, {"Br": 1.0}, None, False, 273.15, 333.15, 0.072, 0.90, -78.0, False,
        {"regio": ("markovnikov", 1)},
    ),
    (
        "通用烯烃氯水亲电加成制邻氯醇 (RDKit 推演)",
        "[C:1]=[C:2]>>[C:1](O)[C:2]Cl",
        {"ClCl": 1.0, "O": 1.0}, {"Cl": 1.0}, None, False, 273.15, 333.15, 0.072, 0.90, -86.0, False,
        {"regio": ("markovnikov", 1)},
    ),
    (
        "通用烯烃液溴亲电加成 (RDKit 推演)",
        "[C:1]=[C:2]>>[C:1](Br)[C:2]Br",
        {"BrBr": 1.0}, {}, None, False, 263.15, 350.15, 0.11, 0.95, -92.0, False,
    ),
    (
        "通用烯烃氯气亲电加成 (RDKit 推演)",
        "[C:1]=[C:2]>>[C:1](Cl)[C:2]Cl",
        {"ClCl": 1.0}, {}, None, False, 263.15, 350.15, 0.11, 0.95, -108.0, False,
    ),
    (
        "通用端烯自由基反马氏 HBr 加成 (hν/BPO / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3]Br",
        {"Br": 1.0}, {}, "cat:radical", False, 273.15, 353.15, 0.072, 0.92, -76.0, False,
    ),
    (
        "通用烯烃马氏加 HBr (端烯 / RDKit 推演)",
        "[C;H2:1]=[C;H1,H0:2]>>[C:1][C:2]Br",
        {"Br": 1.0}, {}, None, False, 273.15, 360.15, 0.08, 0.91, -55.0, False,
    ),
    (
        "通用内烯/环烯亲电加 HBr (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2]Br",
        {"Br": 1.0}, {}, None, False, 273.15, 360.15, 0.076, 0.90, -56.0, False,
        {"regio": ("markovnikov", 2)},
    ),
    (
        "通用烯烃马氏加 HCl (端烯 / RDKit 推演)",
        "[CX3:1]=[CX3H2:2]>>[C:1](Cl)[CH3:2]",
        {"Cl": 1.0}, {}, None, False, 273.15, 350.15, 0.065, 0.91, -60.0, False,
    ),
    (
        "通用内烯/环烯亲电加 HCl (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2]Cl",
        {"Cl": 1.0}, {}, None, False, 273.15, 355.15, 0.062, 0.90, -60.0, False,
        {"regio": ("markovnikov", 2)},
    ),
    (
        "通用烯烃酸催化水合成醇 (端烯 / RDKit 推演)",
        "[C;H2:1]=[C;H1,H0:2]>>[C:1][C:2]O",
        {"O": 1.0}, {}, "acid:hydration", False, 323.15, 420.15, 0.045, 0.85, -36.0, False,
    ),
    (
        "通用内烯/环烯酸催化水合成醇 (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2]O",
        {"O": 1.0}, {}, "acid:hydration", False, 323.15, 420.15, 0.042, 0.84, -36.0, False,
        {"regio": ("markovnikov", 2)},
    ),
    (
        "通用烯烃羟汞化-脱汞马氏水合 (4 C=C + 4 Hg(OAc)2 + NaBH4 / RDKit 推演)",
        "[C;H2:1]=[C;H1,H0:2]>>[C:1][C:2]O",
        {"CC(=O)[O][Hg][O]C(C)=O": 4.0, "O": 8.0, "[BH4-].[Na+]": 1.0},
        {"[Hg]": 4.0, "CC(=O)O": 8.0, "O[B-](O)(O)O.[Na+]": 1.0},
        None, False, 273.15, 333.15, 0.064, 0.94, -220.0, False,
        {"sub_coeff": 4.0},
    ),
    (
        "通用环烯低温臭氧化还原断裂成二羰基 (RDKit 推演)",
        "([CH1;R:1]=[CH1;R:2])>>([CH1:1]=O.[CH1:2]=O)",
        {"O=[O+][O-]": 1.0, "CSC": 1.0}, {"CS(C)=O": 1.0}, None, True, 188.15, 273.15, 0.072, 0.92, -210.0, False,
    ),
    (
        "通用开链烯低温臭氧化还原断裂成醛酮 (RDKit 推演)",
        "[C;!R:1]=[C;!R:2]>>[C:1]=O.[C:2]=O",
        {"O=[O+][O-]": 1.0, "CSC": 1.0}, {"CS(C)=O": 1.0}, None, True, 188.15, 273.15, 0.072, 0.92, -210.0, False,
    ),
    (
        "通用烯烃 mCPBA 环氧化 (RDKit 推演)",
        "[C:1]=[C:2]>>[C:1]1O[C:2]1",
        {"O=C(OO)c1cccc(Cl)c1": 1.0}, {"O=C(O)c1cccc(Cl)c1": 1.0}, None, False, 273.15, 330.15, 0.07, 0.92, -85.0, False,
    ),
    (
        "通用炔烃 Lindlar 半氢化制烯烃 (RDKit 推演)",
        "[C:1]#[C:2]>>[C:1]=[C:2]",
        {"[H][H]": 1.0}, {}, "Lindlar", False, 273.15, 338.15, 0.065, 0.93, -155.0, False,
    ),
    (
        "通用端炔酸催化水合制甲基酮 (RDKit 推演)",
        "[#6:1][C:2]#[CH1:3]>>[#6:1][C:2](=O)[CH3:3]",
        {"O": 1.0}, {}, "acid:hydration", False, 333.15, 395.15, 0.05, 0.88, -110.0, False,
    ),
    (
        "通用内炔酸催化水合成酮 (RDKit 推演)",
        "[#6:1][C:2]#[C:3][#6:4]>>[#6:1][C:2](=O)[CH2:3][#6:4]",
        {"O": 1.0}, {}, "acid:hydration", False, 343.15, 413.15, 0.045, 0.86, -108.0, False,
    ),

    # ---- 7. 氧化与还原（全部采用精确氧化还原整数计量配平！） ----
    (
        "通用醛酮 NaBH4 还原成醇 (4 R2C=O + NaBH4 + 4 H2O / RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(Cl)=O);!$(C(N)=O):1]=[O:2]>>[C:1][O:2]",
        {"[BH4-].[Na+]": 1.0, "O": 4.0}, {"O[B-](O)(O)O.[Na+]": 1.0},
        None, False, 273.15, 355.15, 0.085, 0.94, -224.0, False,
        {"sub_coeff": 4.0},
    ),
    (
        "通用醛酮 NaBH4 甲醇还原成醇 (4 R2C=O + NaBH4 + 4 MeOH / RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(Cl)=O);!$(C(N)=O):1]=[O:2]>>[C:1][O:2]",
        {"[BH4-].[Na+]": 1.0, "CO": 4.0}, {"CO[B-](OC)(OC)OC.[Na+]": 1.0},
        None, False, 263.15, 345.15, 0.090, 0.95, -220.0, False,
        {"sub_coeff": 4.0, "priority": 210},
    ),
    (
        "通用醛酮 NaBH4 乙醇还原成醇 (4 R2C=O + NaBH4 + 4 EtOH / RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(Cl)=O);!$(C(N)=O):1]=[O:2]>>[C:1][O:2]",
        {"[BH4-].[Na+]": 1.0, "CCO": 4.0}, {"CCO[B-](OCC)(OCC)OCC.[Na+]": 1.0},
        None, False, 263.15, 355.15, 0.090, 0.95, -220.0, False,
        {"sub_coeff": 4.0, "priority": 210},
    ),
    (
        "通用醛酮 NaBH4 无水还原生成烷氧基硼氢化钠 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(Cl)=O);!$(C(N)=O):1]=[O:2]>>([C:1][O:2][BH3-].[Na+])",
        {"[BH4-].[Na+]": 1.0}, {}, None, True, 273.15, 355.15, 0.085, 0.94, -56.0, False,
    ),
    (
        "通用烷氧基硼氢化钠遇水水解游离醇 (NaBH4 后处理 / RDKit 推演)",
        "([#6:1][O:2][BH3-].[Na+])>>[#6:1][OH1:2]",
        {"O": 4.0}, {"O[B-](O)(O)O.[Na+]": 1.0, "[H][H]": 3.0},
        None, False, 253.15, 363.15, 0.14, 0.98, -148.0, True,
        {"salt_ok": True, "priority": 250},
    ),
    (
        "通用烷氧基硼氢化钠稀盐酸解游离醇 (NaBH4 后处理 / RDKit 推演)",
        "([#6:1][O:2][BH3-].[Na+])>>[#6:1][OH1:2]",
        {"Cl": 1.0, "O": 3.0}, {"OB(O)O": 1.0, "[Cl-].[Na+]": 1.0, "[H][H]": 3.0},
        None, False, 253.15, 363.15, 0.16, 0.98, -172.0, True,
        {"salt_ok": True, "priority": 255},
    ),
    (
        "通用烷氧基硼氢化钠甲醇醇解游离醇 (NaBH4 后处理 / RDKit 推演)",
        "([#6:1][O:2][BH3-].[Na+])>>[#6:1][OH1:2]",
        {"CO": 4.0}, {"CO[B-](OC)(OC)OC.[Na+]": 1.0, "[H][H]": 3.0},
        None, False, 253.15, 353.15, 0.12, 0.96, -135.0, True,
        {"salt_ok": True, "priority": 250},
    ),
    (
        "通用烷氧基硼氢化钠乙醇醇解游离醇 (NaBH4 后处理 / RDKit 推演)",
        "([#6:1][O:2][BH3-].[Na+])>>[#6:1][OH1:2]",
        {"CCO": 4.0}, {"CCO[B-](OCC)(OCC)OCC.[Na+]": 1.0, "[H][H]": 3.0},
        None, False, 253.15, 363.15, 0.12, 0.96, -132.0, True,
        {"salt_ok": True, "priority": 250},
    ),
    (
        "通用羧酸酯 LiAlH4 无水还原第一步 (生成烷氧基铝氢锂中间体 / RDKit 推演)",
        "[C:1](=O)[O:2][#6:3]>>([C:1]O[AlH2-][O:2][#6:3].[Li+])",
        {"[AlH4-].[Li+]": 1.0}, {},
        None, True, 253.15, 350.15, 0.082, 0.94, -95.0, False,
    ),
    (
        "通用烷氧基铝氢锂遇水水解游离醇 (LiAlH4 酯还原后处理 / RDKit 推演)",
        "([#6:1][CH2:2][O:3][AlH2-][O:4][#6:5].[Li+])>>[#6:1][CH2:2][OH1:3].[#6:5][OH1:4]",
        {"O": 4.0}, {"[Li+].[OH-]": 1.0, "[OH][Al]([OH])[OH]": 1.0, "[H][H]": 2.0},
        None, False, 253.15, 363.15, 0.14, 0.97, -145.0, True,
        {"salt_ok": True, "priority": 255},
    ),
    (
        "通用羧酸 LiAlH4 无水还原第一步 (生成铝氧烷锂中间体 / RDKit 推演)",
        "[C:1](=O)[OH1]>>([C:1]O[AlH][O-].[Li+])",
        {"[AlH4-].[Li+]": 1.0}, {"[H][H]": 1.0},
        None, True, 253.15, 350.15, 0.080, 0.93, -110.0, True,
    ),
    (
        "通用铝氧烷锂遇水水解游离伯醇 (LiAlH4 羧酸还原后处理 / RDKit 推演)",
        "([#6:1][CH2:2][O:3][AlH][O-].[Li+])>>[#6:1][CH2:2][OH1:3]",
        {"O": 3.0}, {"[Li+].[OH-]": 1.0, "[OH][Al]([OH])[OH]": 1.0, "[H][H]": 1.0},
        None, False, 253.15, 363.15, 0.14, 0.97, -135.0, True,
        {"salt_ok": True, "priority": 255},
    ),
    (
        "通用有机腈 LiAlH4 无水还原第一步 (生成亚胺铝氢锂中间体 / RDKit 推演)",
        "[#6:1][C:2]#N>>([#6:1][CH2:2][N-][AlH2].[Li+])",
        {"[AlH4-].[Li+]": 1.0}, {},
        None, True, 263.15, 360.15, 0.075, 0.92, -88.0, False,
    ),
    (
        "通用亚胺铝氢锂遇水水解游离伯胺 (LiAlH4 腈还原后处理 / RDKit 推演)",
        "([#6:1][CH2:2][N-][AlH2].[Li+])>>[#6:1][CH2:2]N",
        {"O": 4.0}, {"[Li+].[OH-]": 1.0, "[OH][Al]([OH])[OH]": 1.0, "[H][H]": 2.0},
        None, False, 253.15, 363.15, 0.14, 0.96, -138.0, True,
        {"salt_ok": True, "priority": 255},
    ),
    (
        "通用羧酸酯 DIBAL-H 低温无水还原第一步 (生成半缩醛铝中间体 / RDKit 推演)",
        "[#6:1][C:2](=O)[O:4][#6:3]>>[#6:1][CH1:2]([O:4][#6:3])O[Al]([CH2]C(C)C)[CH2]C(C)C",
        {"CC(C)[CH2][AlH][CH2]C(C)C": 1.0}, {},
        None, True, 188.15, 243.15, 0.070, 0.93, -64.0, False,
    ),
    (
        "通用半缩醛铝中间体遇水水解游离醛与醇 (DIBAL-H 酯还原后处理 / RDKit 推演)",
        "[#6:1][CH1:2]([O:4][#6:3])O[Al]([CH2]C(C)C)[CH2]C(C)C>>[#6:1][CH1:2]=O.[#6:3][OH1:4]",
        {"O": 1.0}, {"CC(C)C[Al](O)CC(C)C": 1.0},
        None, False, 243.15, 343.15, 0.13, 0.96, -48.0, False,
        {"priority": 250},
    ),
    (
        "通用有机腈 DIBAL-H 低温无水还原第一步 (生成亚胺铝中间体 / RDKit 推演)",
        "[#6:1][C:2]#[N:3]>>[#6:1][CH1:2]=[N:3][Al]([CH2]C(C)C)[CH2]C(C)C",
        {"CC(C)[CH2][AlH][CH2]C(C)C": 1.0}, {},
        None, True, 188.15, 248.15, 0.068, 0.92, -62.0, False,
    ),
    (
        "通用亚胺铝中间体遇水水解游离醛 (DIBAL-H 腈还原后处理 / RDKit 推演)",
        "[#6:1][CH1:2]=[N:3][Al]([CH2]C(C)C)[CH2]C(C)C>>[#6:1][CH1:2]=O",
        {"O": 2.0}, {"N": 1.0, "CC(C)C[Al](O)CC(C)C": 1.0},
        None, False, 243.15, 343.15, 0.13, 0.95, -52.0, False,
        {"priority": 250},
    ),
    (
        "通用伯醇 PCC 温和氧化成醛 (3 RCH2OH + 2 PCC / RDKit 推演)",
        "[CH2:1][OH]>>[CH1:1]=O",
        {"O=[Cr](=O)([O-])Cl.[nH+]1ccccc1": 2.0},
        {"c1ccncc1": 2.0, "Cl": 2.0, "O=[Cr]O[Cr]=O": 1.0, "O": 3.0},
        None, True, 283.15, 345.15, 0.065, 0.90, -135.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用仲醇 PCC 温和氧化成酮 (3 R2CHOH + 2 PCC / RDKit 推演)",
        "[#6:1][CH1:2]([OH])[#6:3]>>[#6:1][C:2](=O)[#6:3]",
        {"O=[Cr](=O)([O-])Cl.[nH+]1ccccc1": 2.0},
        {"c1ccncc1": 2.0, "Cl": 2.0, "O=[Cr]O[Cr]=O": 1.0, "O": 3.0},
        None, True, 283.15, 345.15, 0.065, 0.90, -130.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用醛酸性 KMnO4 氧化成羧酸 (5 RCHO + 2 KMnO4 + 3 H2SO4 / RDKit 推演)",
        "[CH1:1]=O>>[C:1](=O)O",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0, "O=S(=O)(O)O": 3.0},
        {"O=S(=O)([O-])[O-].[Mn+2]": 2.0, "O=S(=O)([O-])[O-].[K+].[K+]": 1.0, "O": 3.0},
        None, False, 293.15, 400.15, 0.065, 0.91, -360.0, False,
        {"sub_coeff": 5.0},
    ),
    (
        "通用醛中性 KMnO4 氧化成羧酸 (3 RCHO + 2 KMnO4 + H2O / RDKit 推演)",
        "[CH1:1]=O>>[C:1](=O)O",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0, "O": 1.0},
        {"O=[Mn]=O": 2.0, "[K+].[OH-]": 2.0},
        None, False, 293.15, 400.15, 0.060, 0.89, -210.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用伯醇酸性 KMnO4 氧化成羧酸 (5 RCH2OH + 4 KMnO4 + 6 H2SO4 / RDKit 推演)",
        "[CH2:1][OH]>>[C:1](=O)O",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 4.0, "O=S(=O)(O)O": 6.0},
        {"O=S(=O)([O-])[O-].[Mn+2]": 4.0, "O=S(=O)([O-])[O-].[K+].[K+]": 2.0, "O": 11.0},
        None, False, 303.15, 400.15, 0.055, 0.87, -400.0, False,
        {"sub_coeff": 5.0},
    ),
    (
        "通用伯醇中性 KMnO4 氧化成羧酸 (3 RCH2OH + 4 KMnO4 / RDKit 推演)",
        "[CH2:1][OH]>>[C:1](=O)O",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 4.0},
        {"O=[Mn]=O": 4.0, "[K+].[OH-]": 4.0, "O": 1.0},
        None, False, 303.15, 400.15, 0.052, 0.86, -240.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用仲醇酸性 KMnO4 氧化成酮 (5 R2CHOH + 2 KMnO4 + 3 H2SO4 / RDKit 推演)",
        "[#6:1][CH1:2]([OH])[#6:3]>>[#6:1][C:2](=O)[#6:3]",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0, "O=S(=O)(O)O": 3.0},
        {"O=S(=O)([O-])[O-].[Mn+2]": 2.0, "O=S(=O)([O-])[O-].[K+].[K+]": 1.0, "O": 8.0},
        None, False, 293.15, 395.15, 0.06, 0.89, -310.0, False,
        {"sub_coeff": 5.0},
    ),
    (
        "通用仲醇中性 KMnO4 氧化成酮 (3 R2CHOH + 2 KMnO4 / RDKit 推演)",
        "[#6:1][CH1:2]([OH])[#6:3]>>[#6:1][C:2](=O)[#6:3]",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0},
        {"O=[Mn]=O": 2.0, "[K+].[OH-]": 2.0, "O": 2.0},
        None, False, 293.15, 395.15, 0.056, 0.88, -180.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用仲醇 CrO3 琼斯氧化成酮 (3 R2CHOH + 2 CrO3 + 3 H2SO4 / RDKit 推演)",
        "[#6:1][CH1:2]([OH])[#6:3]>>[#6:1][C:2](=O)[#6:3]",
        {"[O]=[Cr](=[O])=[O]": 2.0, "O=S(=O)(O)O": 3.0},
        {"O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].[Cr+3].[Cr+3]": 1.0, "O": 6.0},
        None, False, 283.15, 370.15, 0.065, 0.90, -192.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用伯醇 CrO3 琼斯氧化成羧酸 (3 RCH2OH + 4 CrO3 + 6 H2SO4 / RDKit 推演)",
        "[CH2:1][OH]>>[C:1](=O)O",
        {"[O]=[Cr](=[O])=[O]": 4.0, "O=S(=O)(O)O": 6.0},
        {"O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].[Cr+3].[Cr+3]": 2.0, "O": 9.0},
        None, False, 283.15, 370.15, 0.062, 0.90, -228.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用醛 CrO3 琼斯氧化成羧酸 (3 RCHO + 2 CrO3 + 3 H2SO4 / RDKit 推演)",
        "[CH1:1]=O>>[C:1](=O)O",
        {"[O]=[Cr](=[O])=[O]": 2.0, "O=S(=O)(O)O": 3.0},
        {"O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].[Cr+3].[Cr+3]": 1.0, "O": 3.0},
        None, False, 283.15, 370.15, 0.066, 0.92, -204.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用甲苯类侧链 KMnO4 氧化成芳甲酸 (5 ArCH3 + 6 KMnO4 + 9 H2SO4 / RDKit 推演)",
        "[c:1][CH3]>>[c:1]C(=O)O",
        {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 6.0, "O=S(=O)(O)O": 9.0},
        {"O=S(=O)([O-])[O-].[Mn+2]": 6.0, "O=S(=O)([O-])[O-].[K+].[K+]": 3.0, "O": 14.0},
        None, False, 353.15, 430.15, 0.035, 0.84, -475.0, False,
        {"sub_coeff": 5.0},
    ),
    (
        "通用芳基硝基催化加氢还原成芳胺 (RDKit 推演)",
        "[c:1][N+](=O)[O-]>>[c:1]N",
        {"[H][H]": 3.0}, {"O": 2.0}, "cat:pd", False, 293.15, 390.15, 0.07, 0.94, -140.0, False,
    ),
    (
        "通用芳基硝基铁粉/盐酸还原 (ArNO2 + 3 Fe + 6 HCl / RDKit 推演)",
        "[c:1][N+](=O)[O-]>>[c:1]N",
        {"[Fe]": 3.0, "Cl": 6.0}, {"Cl[Fe]Cl": 3.0, "O": 2.0}, None, False, 333.15, 410.15, 0.055, 0.90, -110.0, False,
    ),

    # ---- 8. 亲核加成：羰基缩合 / Michael 1,4-共轭加成 / 氰醇 / Mannich / 亚胺 / 肟 / 腙 / Cannizzaro ----
    (
        "通用醛酮 HCN 氰醇亲核加成 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):1]=[O:2]>>[C:1]([O+0H1:2])C#N",
        {"C#N": 1.0}, {}, None, False, 268.15, 333.15, 0.068, 0.90, -48.0, False,
    ),
    (
        "通用醛酮 NaCN/HCl 氰醇亲核加成 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):1]=[O:2]>>[C:1]([O+0H1:2])C#N",
        {"[C-]#N.[Na+]": 1.0, "Cl": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 268.15, 333.15, 0.070, 0.91, -54.0, False,
    ),
    (
        "通用 Michael 1,4-共轭加成 (活性亚甲基 + α,β-不饱和羰基/腈 / RDKit 推演)",
        "[CH2:1]([C:2](=[O,N:3]))[C:4](=[O,N:5]).[CH2,CH1:6]=[CH1,CH0:7][C:8]=[O,N:9]>>[CH1:1]([C:2](=[O,N:3]))([C:4](=[O,N:5]))[C:6][C:7][C:8]=[O,N:9]",
        {}, {}, "base:mild", False, 283.15, 383.15, 0.056, 0.89, -62.0, False,
        {"priority": 265},
    ),
    (
        "通用 Michael 1,4-共轭加成 (活性亚甲基 + 丙烯腈 / RDKit 推演)",
        "[CH2:1]([C:2](=[O:3]))[C:4](=[O:5]).[CH2:6]=[CH1:7][C:8]#[N:9]>>[CH1:1]([C:2](=[O:3]))([C:4](=[O:5]))[CH2:6][CH2:7][C:8]#[N:9]",
        {}, {}, "base:mild", False, 283.15, 383.15, 0.058, 0.90, -64.0, False,
    ),
    (
        "通用 Michael 1,4-氮杂共轭加成 (伯/仲胺 + 丙烯腈 / RDKit 推演)",
        "[N;H2,H1;!$(NC=O):1].[CH2:2]=[CH1:3][C:4]#[N:5]>>[N:1][CH2:2][CH2:3][C:4]#[N:5]",
        {}, {}, None, False, 283.15, 373.15, 0.062, 0.91, -60.0, False,
    ),
    (
        "通用 Michael 1,4-氮杂共轭加成 (伯/仲胺 + α,β-不饱和羰基 / RDKit 推演)",
        "[N;H2,H1;!$(NC=O):1].[CH2:2]=[CH1:3][C:4]=[O:5]>>[N:1][CH2:2][CH2:3][C:4]=[O:5]",
        {}, {}, None, False, 283.15, 373.15, 0.062, 0.91, -58.0, False,
    ),
    (
        "通用酮 Mannich 缩合反应 (酮 + 甲醛 + 仲胺 / RDKit 推演)",
        "[#6:1][C:2](=O)[CH3:3].[N;H1;!$(NC=O):4]>>[#6:1][C:2](=O)[CH2:3]C[N:4]",
        {"C=O": 1.0}, {"O": 1.0}, "acid:general", False, 323.15, 388.15, 0.052, 0.86, -42.0, False,
    ),
    (
        "通用芳香醛 Cannizzaro 歧化反应 (RDKit 推演)",
        "[c:1][CH1:2]=O.[c:3][CH1:4]=O>>[c:1][CH2:2]O.[c:3][C:4](=O)[O-]",
        {"[Na+].[OH-]": 1.0}, {}, None, False, 313.15, 405.15, 0.045, 0.90, -40.0, False,
        {"allow_self": True},
    ),
    (
        "通用醛酮与羟胺缩合成肟 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):1]=O>>[C:1]=NO",
        {"NO": 1.0}, {"O": 1.0}, None, False, 293.15, 385.15, 0.06, 0.91, -22.0, False,
    ),
    (
        "通用醛酮与苯肼缩合成苯腙 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):1]=O>>[C:1]=NNc1ccccc1",
        {"NNc1ccccc1": 1.0}, {"O": 1.0}, None, False, 293.15, 385.15, 0.065, 0.92, -26.0, False,
    ),
    (
        "通用伯胺 Eschweiler-Clarke 还原二甲基化 (RDKit 推演)",
        "[CX4:1][NH2:2]>>[C:1][N:2](C)C",
        {"C=O": 2.0, "O=CO": 2.0}, {"O=C=O": 2.0, "O": 2.0}, None, False, 343.15, 388.15, 0.058, 0.91, -110.0, True,
    ),
    (
        "通用 1,4-二酮与伯胺 Paal-Knorr 缩合制吡咯 (RDKit 推演)",
        "[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6].[NH2;!$(NC=O):7][#6:8]>>[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[n:7]1[#6:8]",
        {}, {"O": 2.0}, "acid:general", False, 323.15, 413.15, 0.064, 0.92, -62.0, False,
    ),
    (
        "通用醛酮与伯胺缩合成亚胺 Schiff 碱 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):1]=O.[NH2;!$(NC=O):2][#6:3]>>[C:1]=[N:2][#6:3]",
        {}, {"O": 1.0}, None, False, 313.15, 410.15, 0.05, 0.88, -18.0, False,
    ),
    (
        "通用 Claisen-Schmidt 交叉羟醛缩合 (RDKit 推演)",
        "[c:1][CH1:2]=O.[CH3:3][C:4](=O)[#6:5]>>[c:1][CH:2]=[CH:3][C:4](=O)[#6:5]",
        {}, {"O": 1.0}, "base:strong", False, 293.15, 375.15, 0.05, 0.87, -28.0, False,
    ),

    # ---- 9. 芳环亲电取代 (EAS) 与醇类氧硝化 ----
    (
        "通用芳环混酸硝化 (RDKit 推演)",
        "[cH1:1]>>[c:1][N+](=O)[O-]",
        {"O=[N+]([O-])O": 1.0}, {"O": 1.0}, "acid:nitration", False, 303.15, 380.15, 0.05, 0.88, -122.0, False,
    ),
    (
        "通用脂肪醇混酸硝酸酯化 / 氧硝化 (RDKit 推演)",
        "[CX4;H3,H2,H1:1][OX2H1:2]>>[C:1][O:2][N+](=O)[O-]",
        {"O=[N+]([O-])O": 1.0}, {"O": 1.0}, "acid:nitration", False, 268.15, 328.15, 0.056, 0.88, -115.0, False,
    ),
    (
        "通用芳环催化溴代 (RDKit 推演)",
        "[cH1:1]>>[c:1]Br",
        {"BrBr": 1.0}, {"Br": 1.0}, "cat:lewis_fc", False, 293.15, 380.15, 0.055, 0.89, -45.0, True,
    ),
    (
        "通用芳环催化氯代 (RDKit 推演)",
        "[cH1:1]>>[c:1]Cl",
        {"ClCl": 1.0}, {"Cl": 1.0}, "cat:lewis_fc", False, 293.15, 380.15, 0.055, 0.89, -52.0, True,
    ),
    (
        "通用 Friedel-Crafts 芳环酰基化 (RDKit 推演)",
        "[cH1:1].[C:2](=[O:3])Cl>>[c:1][C:2](=[O:3])",
        {}, {"Cl": 1.0}, "cat:lewis_fc", True, 293.15, 390.15, 0.05, 0.87, -48.0, True,
    ),
    (
        "通用 Friedel-Crafts 芳环/富电子杂芳环酸酐酰基化 (RDKit 推演)",
        "[cH1:1].[C;!R:2](=[O:3])[O;!R:5][C;!R:6](=[O:7])>>[c:1][C:2](=[O:3]).[C:6](=[O:7])[O:5]",
        {}, {}, "cat:lewis_fc", True, 283.15, 390.15, 0.055, 0.89, -46.0, False,
    ),
    (
        "通用 Friedel-Crafts 芳环烷基化 (R-Cl / RDKit 推演)",
        "[cH1:1].[CX4:2]Cl>>[c:1][C:2]",
        {}, {"Cl": 1.0}, "cat:lewis_fc", True, 293.15, 385.15, 0.048, 0.82, -38.0, True,
    ),
    (
        "通用 Friedel-Crafts 芳环烷基化 (R-Br / RDKit 推演)",
        "[cH1:1].[CX4:2]Br>>[c:1][C:2]",
        {}, {"Br": 1.0}, "cat:lewis_fc", True, 293.15, 385.15, 0.050, 0.84, -38.0, True,
    ),
    (
        "通用芳环浓硫酸磺化 (RDKit 推演)",
        "[cH1:1]>>[c:1]S(=O)(=O)O",
        {"O=S(=O)(O)O": 1.0}, {"O": 1.0}, None, False, 353.15, 465.15, 0.038, 0.84, -62.0, False,
    ),
    (
        "通用富电子芳环 Vilsmeier-Haack 无水甲酰化第一步 (DMF/POCl3 制亚胺盐 / RDKit 推演)",
        "[cH1:1]>>([c:1][CH1]=[N+](C)C.[Cl-])",
        {"CN(C)C=O": 1.0, "O=P(Cl)(Cl)Cl": 1.0},
        {"O=P(O)(Cl)Cl": 1.0},
        None, True, 278.15, 383.15, 0.062, 0.91, -68.0, False,
    ),
    (
        "通用 Vilsmeier 亚胺盐遇水水解游离芳香醛 (RDKit 推演)",
        "([c:1][CH1]=[N+](C)C.[Cl-])>>[c:1]C=O",
        {"O": 1.0}, {"CNC": 1.0, "Cl": 1.0},
        None, False, 268.15, 373.15, 0.14, 0.96, -42.0, True,
        {"salt_ok": True, "priority": 250},
    ),
    (
        "通用酚类 Kolbe-Schmitt 邻位羧化 (CO2/NaOH / RDKit 推演)",
        "[c:1]([OH1])[cH1:2]>>([c:1](O)[c:2]C(=O)[O-].[Na+])",
        {"O=C=O": 1.0, "[Na+].[OH-]": 1.0}, {"O": 1.0},
        None, False, 383.15, 453.15, 0.044, 0.85, -58.0, False,
    ),
    (
        "通用芳环 Gattermann-Koch 高压甲酰化 (CO/AlCl3/CuCl / RDKit 推演)",
        "[cH1:1]>>[c:1]C=O",
        {"[C-]#[O+]": 1.0}, {}, "AlCl3", True, 293.15, 373.15, 0.048, 0.86, -42.0, False,
    ),

    # ---- 10. 亲核重排：Beckmann / Baeyer-Villiger / Pinacol / Hofmann / Curtius / Benzilic / Fries / Favorskii ----
    (
        "通用环酮肟 Beckmann 酸催化扩环重排制内酰胺 (RDKit 推演)",
        "[#6;R:1]([CX4;R:2][#6:3])=[NX2:4][OH1]>>[#6:1](=O)[NH1:4][C:2][#6:3]",
        {}, {}, "acid:general", False, 353.15, 433.15, 0.052, 0.90, -88.0, False,
    ),
    (
        "通用开链酮肟 Beckmann 酸催化重排制酰胺 (RDKit 推演)",
        "[#6:1][C;!R:2](=[NX2:3][OH1])[#6:4]>>[#6:1][C:2](=O)[NH1:3][#6:4]",
        {}, {}, "acid:general", False, 353.15, 433.15, 0.052, 0.89, -86.0, False,
    ),
    (
        "通用环酮 Baeyer-Villiger 氧化扩环制内酯 (RDKit 推演)",
        "[CX3;R:1](=O)[CX4;R:2]>>[C:1](=O)O[C:2]",
        {"O=C(OO)c1cccc(Cl)c1": 1.0}, {"O=C(O)c1cccc(Cl)c1": 1.0},
        None, False, 283.15, 348.15, 0.054, 0.90, -132.0, False,
        {"regio": ("bv_migratory", 2)},
    ),
    (
        "通用芳酮 Baeyer-Villiger 氧化成酚酯 (RDKit 推演)",
        "[c:1][C:2](=O)[#6:3]>>[c:1]O[C:2](=O)[#6:3]",
        {"O=C(OO)c1cccc(Cl)c1": 1.0}, {"O=C(O)c1cccc(Cl)c1": 1.0},
        None, False, 288.15, 348.15, 0.05, 0.88, -125.0, False,
    ),
    (
        "通用脂肪开链酮 Baeyer-Villiger 氧化重排成酯 (RDKit 推演)",
        "[CX4:1][C;!R:2](=O)[CX4:3]>>[C:1]O[C:2](=O)[C:3]",
        {"O=C(OO)c1cccc(Cl)c1": 1.0}, {"O=C(O)c1cccc(Cl)c1": 1.0},
        None, False, 288.15, 353.15, 0.050, 0.86, -122.0, False,
        {"regio": ("bv_migratory", 1)},
    ),
    (
        "通用邻二醇 Pinacol 酸催化重排制酮 (RDKit 推演)",
        "[#6:1][C:2]([#6:3])([OH1:4])[C:5]([#6:6])([#6:7])[OH1]>>[#6:1][C:2]([#6:3])([#6:6])[C:5](=[O:4])[#6:7]",
        {}, {"O": 1.0}, "acid:general", False, 343.15, 423.15, 0.055, 0.90, -68.0, False,
    ),
    (
        "通用伯酰胺 Hofmann 溴代降解重排制伯胺 (RDKit 推演)",
        "[#6:1][C:2](=O)[NH2:3]>>[#6:1][NH2:3]",
        {"BrBr": 1.0, "[Na+].[OH-]": 4.0},
        {"O=C([O-])[O-].[Na+].[Na+]": 1.0, "[Br-].[Na+]": 2.0, "O": 2.0},
        None, False, 323.15, 383.15, 0.052, 0.88, -165.0, False,
    ),
    (
        "通用酰基叠氮 Curtius 热重排水解制降碳伯胺 (RDKit 推演)",
        "[#6:1][C:2](=O)[N:3]=[N+]=[N-]>>[#6:1][NH2:3]",
        {"O": 1.0}, {"N#N": 1.0, "O=C=O": 1.0},
        None, False, 333.15, 423.15, 0.060, 0.92, -195.0, True,
    ),
    (
        "通用酰基叠氮 Curtius 热重排制异氰酸酯 (无水 / RDKit 推演)",
        "[#6:1][C:2](=O)[N:3]=[N+]=[N-]>>[#6:1][N:3]=[C:2]=O",
        {}, {"N#N": 1.0}, None, True, 333.15, 423.15, 0.062, 0.93, -175.0, True,
    ),
    (
        "通用 1,2-二酮二苯羟乙酸重排 (Benzilic acid / RDKit 推演)",
        "[#6:1][C:2](=O)[C:3](=O)[#6:4]>>([#6:1][C:2]([#6:4])(O)[C:3](=O)[O-].[Na+])",
        {"[Na+].[OH-]": 1.0}, {}, None, False, 353.15, 423.15, 0.050, 0.88, -68.0, False,
    ),
    (
        "通用酚酯 Fries 路易斯酸重排制对羟基芳酮 (RDKit 推演)",
        "[#6:1][C:2](=O)[O:3][c:4]1[c:5][c:6][cH1:7][c:8][c:9]1>>[#6:1][C:2](=O)[c:7]1[c:6][c:5][c:4]([OH1:3])[c:9][c:8]1",
        {}, {}, "cat:lewis_fc", True, 383.15, 463.15, 0.046, 0.85, -45.0, False,
    ),
    (
        "通用 α-氯代环酮 Favorskii 缩环重排 (RDKit 推演)",
        "[CX3;R:1](=O)[CX4;R:2](Cl)[CX4;R:3]>>([C:1](C(=O)[O-])[C:3].[Na+])",
        {"[Na+].[OH-]": 2.0}, {"[Cl-].[Na+]": 1.0, "O": 1.0},
        None, False, 313.15, 393.15, 0.050, 0.86, -84.0, False,
    ),
    (
        "通用 α-溴代环酮 Favorskii 缩环重排 (RDKit 推演)",
        "[CX3;R:1](=O)[CX4;R:2](Br)[CX4;R:3]>>([C:1](C(=O)[O-])[C:3].[Na+])",
        {"[Na+].[OH-]": 2.0}, {"[Br-].[Na+]": 1.0, "O": 1.0},
        None, False, 313.15, 393.15, 0.052, 0.87, -86.0, False,
    ),

    # ---- 11. 亲电重排（富电子重排）：Stevens / Sommelet-Hauser / [1,2]- & [2,3]-Wittig / Brook ----
    (
        "通用苄基三甲基季铵盐 Sommelet-Hauser [2,3]-亲电重排 (RDKit 推演)",
        "([c:1]1([CH2:2][N+:3]([CH3:4])([CH3:5])[CH3:6])[cH1:7][c:8][c:9][c:10][c:11]1.[Br-])>>[c:1]1([CH2:2][N+0:3]([CH3:5])[CH3:6])[c:7]([CH3:4])[c:8][c:9][c:10][c:11]1",
        {"[NH2-].[Na+]": 1.0}, {"[Br-].[Na+]": 1.0, "N": 1.0},
        None, True, 233.15, 323.15, 0.058, 0.88, -76.0, False,
        {"salt_ok": True},
    ),
    (
        "通用苄基季铵盐 Stevens [1,2]-亲电重排 (RDKit 推演)",
        "([c:1][CH2:2][N+:3]([CH3:4])([CH3:5])[CH3:6].[Br-])>>[c:1][CH1:2]([CH3:4])[N+0:3]([CH3:5])[CH3:6]",
        {"[Li][CH2]CCC": 1.0}, {"[Br-].[Li+]": 1.0, "CCCC": 1.0},
        None, True, 233.15, 353.15, 0.058, 0.86, -84.0, True,
        {"salt_ok": True},
    ),
    (
        "通用烯丙基苄醚 [2,3]-Wittig σ-重排制高烯丙醇锂 (n-BuLi / RDKit 推演)",
        "[c:1][CH2:2][O:3][CH2:4][CH1:5]=[CH2:6]>>([c:1][CH1:2]([O-:3])[CH1:6]=[CH1:5][CH3:4].[Li+])",
        {"[Li][CH2]CCC": 1.0}, {"CCCC": 1.0},
        None, True, 188.15, 288.15, 0.060, 0.90, -92.0, True,
    ),
    (
        "通用苄基醚 [1,2]-Wittig 亲电重排制仲醇锂 (n-BuLi / RDKit 推演)",
        "[c:1][CH2:2][O:3][#6:4]>>([c:1][CH1:2]([O-:3])[#6:4].[Li+])",
        {"[Li][CH2]CCC": 1.0}, {"CCCC": 1.0},
        None, True, 188.15, 298.15, 0.056, 0.87, -86.0, True,
    ),
    (
        "通用 α-三甲基硅基甲醇 Brook 硅迁移亲电重排 (RDKit 推演)",
        "[#6:1][CH1:2]([OH1:3])[Si:4](C)(C)C>>[#6:1][CH2:2][O:3][Si:4](C)(C)C",
        {}, {}, "base:strong", True, 263.15, 343.15, 0.066, 0.93, -64.0, False,
    ),

    # ---- 12. 芳胺重氮化与 Sandmeyer（匹配完整 [Cl-] 盐并精确配平） ----
    (
        "通用芳胺低温重氮化 (RDKit 推演)",
        "[c:1][NH2]>>([c:1][N+]#N.[Cl-])",
        {"O=N[O-].[Na+]": 1.0, "Cl": 2.0}, {"O": 2.0, "[Cl-].[Na+]": 1.0}, None, False, 265.15, 293.15, 0.06, 0.90, -50.0, False,
    ),
    (
        "通用芳胺与亚硝酸/盐酸低温重氮化 (ArNH2 + HNO2 + HCl / RDKit 推演)",
        "[c:1][NH2]>>([c:1][N+]#N.[Cl-])",
        {"O=NO": 1.0, "Cl": 1.0}, {"O": 2.0}, None, False, 265.15, 293.15, 0.065, 0.90, -48.0, False,
        {"priority": 268},
    ),
    (
        "通用芳胺盐酸盐与亚硝酸低温重氮化 (ArNH3Cl + HNO2 / RDKit 推演)",
        "([c:1][NH3+].[Cl-])>>([c:1][N+]#N.[Cl-])",
        {"O=NO": 1.0}, {"O": 2.0}, None, False, 265.15, 293.15, 0.065, 0.90, -46.0, False,
        {"salt_ok": True, "priority": 268},
    ),
    (
        "通用芳胺盐酸盐与 NaNO2/HCl 低温重氮化 (RDKit 推演)",
        "([c:1][NH3+].[Cl-])>>([c:1][N+]#N.[Cl-])",
        {"O=N[O-].[Na+]": 1.0, "Cl": 1.0}, {"[Cl-].[Na+]": 1.0, "O": 2.0}, None, False, 265.15, 293.15, 0.062, 0.90, -48.0, False,
        {"salt_ok": True, "priority": 266},
    ),
    (
        "通用重氮盐水解成酚 (RDKit 推演)",
        "([c:1][N+]#N.[Cl-])>>[c:1]O",
        {"O": 1.0}, {"N#N": 1.0, "Cl": 1.0}, None, False, 323.15, 390.15, 0.055, 0.85, -45.0, True,
        {"salt_ok": True},
    ),
    (
        "通用重氮盐 Sandmeyer 氯代 (RDKit 推演)",
        "([c:1][N+]#N.[Cl-])>>[c:1]Cl",
        {}, {"N#N": 1.0}, "CuCl", False, 293.15, 365.15, 0.06, 0.88, -55.0, True,
        {"salt_ok": True},
    ),
    (
        "通用重氮盐 Sandmeyer 溴代 (RDKit 推演)",
        "([c:1][N+]#N.[Cl-])>>[c:1]Br",
        {"[Br-].[Na+]": 1.0}, {"N#N": 1.0, "[Cl-].[Na+]": 1.0}, "CuBr", False, 293.15, 365.15, 0.06, 0.87, -55.0, True,
        {"salt_ok": True},
    ),
    (
        "通用重氮盐 Sandmeyer 氰化 (RDKit 推演)",
        "([c:1][N+]#N.[Cl-])>>[c:1]C#N",
        {"[C-]#N.[Na+]": 1.0}, {"N#N": 1.0, "[Cl-].[Na+]": 1.0}, "CuCN", False, 293.15, 368.15, 0.055, 0.86, -50.0, True,
        {"salt_ok": True},
    ),
    (
        "通用重氮盐碘代制芳基碘 (RDKit 推演)",
        "([c:1][N+]#N.[Cl-])>>[c:1]I",
        {"[I-].[K+]": 1.0}, {"N#N": 1.0, "[Cl-].[K+]": 1.0}, None, False, 288.15, 353.15, 0.065, 0.90, -52.0, True,
        {"salt_ok": True},
    ),
    (
        "通用重氮偶联制偶氮染料 (RDKit 推演)",
        "([c:1][N+]#N.[Cl-]).[cH1:2]1[c:3][c:4]([OH])[c:5][c:6][c:7]1>>[c:1]N=N[c:2]1[c:3][c:4](O)[c:5][c:6][c:7]1",
        {}, {"Cl": 1.0}, "base:mild", False, 273.15, 303.15, 0.065, 0.91, -48.0, False,
        {"salt_ok": True},
    ),

    # ---- 13. 叠氮化、点击化学 (Click)、缩醛/硅醚/Boc 保护与脱保护 ----
    (
        "通用酰氯制备酰基叠氮 (RDKit 推演)",
        "[C:1](=[O:2])Cl>>[C:1](=[O:2])N=[N+]=[N-]",
        {"[N-]=[N+]=[N-].[Na+]": 1.0}, {"[Cl-].[Na+]": 1.0}, None, False, 273.15, 315.15, 0.07, 0.93, -42.0, False,
    ),
    (
        "通用 CuAAC 点击化学制 1,2,3-三唑 (RDKit 推演)",
        "[#6:1][N]=[N+]=[N-].[#6:2][C:3]#[CH1:4]>>[#6:1]n1nn[c:3]([#6:2])[c:4]1",
        {}, {}, "CuCl", False, 293.15, 353.15, 0.065, 0.95, -180.0, False,
    ),
    (
        "通用醛酮乙二醇缩醛/缩酮保护 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)Cl):1]=O>>[C:1]1OCCO1",
        {"OCCO": 1.0}, {"O": 1.0}, "acid:fischer_esterification", False, 333.15, 415.15, 0.045, 0.89, -12.0, False,
    ),
    (
        "通用乙二醇缩醛/缩酮酸催化脱保护 (RDKit 推演)",
        "[C:1]1OCCO1>>[C:1]=O",
        {"O": 1.0}, {"OCCO": 1.0}, "acid:hydrolysis", False, 313.15, 383.15, 0.05, 0.94, 12.0, False,
    ),
    (
        "通用醇 TMSCl 硅醚保护 (RDKit 推演)",
        "[CX4:1][OH1]>>[C:1]O[Si](C)(C)C",
        {"C[Si](C)(C)Cl": 1.0}, {"Cl": 1.0}, "base:mild", True, 273.15, 338.15, 0.07, 0.93, -34.0, False,
    ),
    (
        "通用伯胺 Boc 保护 (RDKit 推演)",
        "[#6;!$(C=O):1][NH2]>>[#6:1]NC(=O)OC(C)(C)C",
        {"CC(C)(C)OC(=O)OC(=O)OC(C)(C)C": 1.0}, {"CC(C)(C)O": 1.0, "O=C=O": 1.0}, None, False, 293.15, 355.15, 0.06, 0.93, -36.0, True,
    ),
    (
        "通用 N-Boc 氨基酸催化脱保护 (RDKit 推演)",
        "[#6:1][NH1]C(=O)OC(C)(C)C>>[#6:1]N",
        {}, {"C=C(C)C": 1.0, "O=C=O": 1.0}, "acid:general", False, 293.15, 355.15, 0.07, 0.95, -24.0, True,
    ),
    (
        "通用芳基甲醚 HI 脱甲基制酚 (RDKit 推演)",
        "[c:1]O[CH3]>>[c:1]O",
        {"I": 1.0}, {"CI": 1.0}, None, False, 363.15, 435.15, 0.048, 0.91, -18.0, False,
    ),
    (
        "通用醇 TBSCl 硅醚保护 (RDKit 推演)",
        "[CX4:1][OH1]>>[C:1]O[Si](C)(C)C(C)(C)C",
        {"CC(C)(C)[Si](C)(C)Cl": 1.0}, {"Cl": 1.0}, "base:mild", True, 273.15, 338.15, 0.066, 0.94, -50.0, False,
    ),
    (
        "通用 TBS 硅醚 TBAF 氟离子脱保护 (RDKit 推演)",
        "[#6:1]O[Si](C)(C)C(C)(C)C>>[#6:1]O",
        {"CCCC[N+](CCCC)(CCCC)CCCC.[F-]": 1.0, "O": 1.0},
        {"CC(C)(C)[Si](C)(C)F": 1.0, "CCCC[N+](CCCC)(CCCC)CCCC.[OH-]": 1.0},
        None, False, 273.15, 338.15, 0.070, 0.95, -66.0, False,
    ),
    (
        "通用 TBS 硅醚酸催化脱保护 (RDKit 推演)",
        "[#6:1][O:2][Si](C)(C)C(C)(C)C>>[#6:1][OH1:2]",
        {"O": 1.0},
        {"CC(C)(C)[Si](C)(C)O": 1.0},
        "acid:hydrolysis", False, 283.15, 363.15, 0.062, 0.92, -32.0, False,
        {"priority": 225},
    ),
    (
        "通用醇 3,4-二氢吡喃 (DHP) 酸催化 THP 保护 (RDKit 推演)",
        "[CX4:1][OH1]>>[C:1]OC1CCCCO1",
        {"C1=COCCC1": 1.0}, {}, "acid:general", True, 278.15, 338.15, 0.064, 0.93, -42.0, False,
    ),

    # ---- 14. 缩合、碘仿、脱氧还原与杂环合成 ----
    (
        "通用脂肪醛自身羟醛缩合脱水 (RDKit 推演)",
        "[#6:1][CH1:2]=O.[#6:3][CH2:4][CH1:5]=O>>[#6:1][CH:2]=[C:4]([#6:3])[CH:5]=O",
        {}, {"O": 1.0}, "base:strong", False, 303.15, 373.15, 0.048, 0.85, -26.0, False,
        {"allow_self": True, "priority": 175},
    ),
    (
        "通用 Knoevenagel 缩合：醛 + 丙二酸制不饱和酸 (RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=CC(=O)O",
        {"O=C(O)CC(=O)O": 1.0}, {"O=C=O": 1.0, "O": 1.0}, "base:mild", False, 343.15, 400.15, 0.05, 0.88, -28.0, True,
        {"priority": 225},
    ),
    (
        "通用 Knoevenagel 缩合：醛 + 丙二酸二乙酯 (RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=C(C(=O)OCC)C(=O)OCC",
        {"CCOC(=O)CC(=O)OCC": 1.0}, {"O": 1.0}, "base:mild", False, 323.15, 390.15, 0.05, 0.88, -24.0, False,
        {"priority": 225},
    ),
    (
        "通用甲基酮碘仿反应 (RDKit 推演)",
        "[#6:1][C:2](=O)[CH3]>>[#6:1][C:2](=O)O",
        {"II": 3.0, "[Na+].[OH-]": 3.0}, {"IC(I)I": 1.0, "[I-].[Na+]": 3.0, "O": 2.0}, None, False, 293.15, 360.15, 0.06, 0.90, -115.0, False,
    ),
    (
        "通用醛酮 Clemmensen 脱氧还原 (RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][CH2:2][#6:3]",
        {"[Zn]": 2.0, "Cl": 4.0}, {"Cl[Zn]Cl": 2.0, "O": 1.0}, None, False, 343.15, 395.15, 0.048, 0.86, -95.0, False,
    ),
    (
        "通用醛酮 Wolff-Kishner 脱氧还原 (RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][CH2:2][#6:3]",
        {"NN": 1.0}, {"N#N": 1.0, "O": 1.0}, "base:strong", False, 413.15, 485.15, 0.045, 0.88, -85.0, True,
    ),
    (
        "通用伯酰胺 SOCl2 脱水制腈 (RDKit 推演)",
        "[#6:1][C:2](=O)[NH2]>>[#6:1][C:2]#N",
        {"O=S(Cl)Cl": 1.0}, {"O=S=O": 1.0, "Cl": 2.0}, None, True, 323.15, 385.15, 0.055, 0.90, -45.0, True,
    ),
    (
        "通用伯酰胺十氧化四磷 (P4O10) 脱水制腈 (RDKit 推演)",
        "[#6:1][C:2](=O)[NH2]>>[#6:1][C:2]#N",
        {"O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3": 0.5}, {"O=P(=O)O": 2.0}, None, True, 363.15, 480.15, 0.062, 0.92, -62.0, False,
    ),
    (
        "通用有机腈碱催化水解制羧酸 (RDKit 推演)",
        "[#6:1][C:2]#N>>[#6:1][C:2](=O)O",
        {"O": 2.0}, {"N": 1.0}, "base:strong", False, 353.15, 420.15, 0.045, 0.90, -42.0, True,
    ),
    (
        "通用苄醇 MnO2 选择性氧化成芳醛 (RDKit 推演)",
        "[c:1][CH2:2][OH1]>>[c:1][CH:2]=O",
        {"O=[Mn]=O": 1.0}, {"[Mn+2].[O-2]": 1.0, "O": 1.0}, None, False, 293.15, 378.15, 0.055, 0.92, -70.0, False,
    ),
    (
        "通用烯丙醇 MnO2 选择性氧化成烯醛 (RDKit 推演)",
        "[C:1]=[C:3][CH2:2][OH1]>>[C:1]=[C:3][CH:2]=O",
        {"O=[Mn]=O": 1.0}, {"[Mn+2].[O-2]": 1.0, "O": 1.0}, None, False, 293.15, 378.15, 0.055, 0.91, -68.0, False,
    ),
    (
        "通用邻苯二胺与羧酸缩合成苯并咪唑 (RDKit 推演)",
        "[c:1]1([NH2])[c:2]([NH2])[c:3][c:4][c:5][c:6]1.[#6:7][C:8](=O)[OH1]>>[c:1]12[nH][c:8]([#6:7])n[c:2]1[c:3][c:4][c:5][c:6]2",
        {}, {"O": 2.0}, "acid:general", False, 353.15, 418.15, 0.055, 0.90, -45.0, False,
    ),
    (
        "通用醛/酮与伯胺高压催化还原胺化 (Raney Ni / RDKit 推演)",
        "[#6:1][C:2](=O)[#6,#1:3].[NH2:4][#6:5]>>[#6:1][CH:2]([#6,#1:3])[NH:4][#6:5]",
        {"[H][H]": 1.0}, {"O": 1.0}, "cat:raney_ni", False, 323.15, 460.15, 0.052, 0.90, -84.0, False,
    ),
    (
        "通用亚胺催化加氢还原制胺 (Raney Ni / RDKit 推演)",
        "[#6:1][C:2]=[N:3][#6:4]>>[#6:1][CH:2][NH:3][#6:4]",
        {"[H][H]": 1.0}, {}, "cat:raney_ni", False, 298.15, 410.15, 0.068, 0.94, -78.0, False,
    ),
    (
        "通用腈类高压催化加氢制伯胺 (Raney Ni / RDKit 推演)",
        "[#6:1][C:2]#[N:3]>>[#6:1][CH2:2][NH2:3]",
        {"[H][H]": 2.0}, {}, "cat:raney_ni", False, 313.15, 440.15, 0.058, 0.92, -125.0, False,
    ),
    (
        "通用醛/酮催化加氢还原制醇 (Raney Ni / RDKit 推演)",
        "[#6:1][C:2](=O)[#6,#1:3]>>[#6:1][CH:2](O)[#6,#1:3]",
        {"[H][H]": 1.0}, {}, "cat:raney_ni", False, 303.15, 420.15, 0.062, 0.94, -70.0, False,
    ),

    # ---- 15. 有机锂 (n-BuLi / MeLi / PhLi / ArLi) 转化（严格区分大位阻非亲核 t-BuLi：t-BuLi 仅走锂-卤交换与强碱拔氢，绝不亲核进攻！） ----
    (
        "通用芳基溴锂-卤交换 (t-BuLi 2 当量, -78°C / RDKit 推演)",
        "[c:1]Br>>[c:1][Li]",
        {"[Li][C](C)(C)C": 2.0}, {"C=C(C)C": 1.0, "CC(C)C": 1.0, "[Br-].[Li+]": 1.0}, None, True, 178.15, 243.15, 0.075, 0.95, -95.0, True,
    ),
    (
        "通用芳基碘锂-卤交换 (t-BuLi 2 当量, -78°C / RDKit 推演)",
        "[c:1]I>>[c:1][Li]",
        {"[Li][C](C)(C)C": 2.0}, {"C=C(C)C": 1.0, "CC(C)C": 1.0, "[I-].[Li+]": 1.0}, None, True, 178.15, 243.15, 0.078, 0.96, -98.0, True,
    ),
    (
        "通用芳基溴锂-卤交换 (n-BuLi, -78°C / RDKit 推演)",
        "[c:1]Br>>[c:1][Li]",
        {"[Li][CH2]CCC": 1.0}, {"CCCCBr": 1.0}, None, True, 178.15, 238.15, 0.072, 0.93, -68.0, False,
    ),
    (
        "通用芳基碘锂-卤交换 (n-BuLi, -78°C / RDKit 推演)",
        "[c:1]I>>[c:1][Li]",
        {"[Li][CH2]CCC": 1.0}, {"CCCCI": 1.0}, None, True, 178.15, 238.15, 0.074, 0.94, -70.0, False,
    ),
    (
        "通用端炔正丁基锂去质子化制炔基锂 (-78°C / RDKit 推演)",
        "[#6:1][C:2]#[CH1:3]>>[#6:1][C:2]#[C:3][Li]",
        {"[Li][CH2]CCC": 1.0}, {"CCCC": 1.0}, None, True, 178.15, 278.15, 0.080, 0.96, -108.0, True,
    ),
    (
        "通用亲核有机锂干冰羧化制羧酸锂盐 (排除非亲核 t-BuLi / RDKit 推演)",
        "[#6;!$([CX4](C)(C)C):1][Li]>>([#6:1]C(=O)[O-].[Li+])",
        {"O=C=O": 1.0}, {}, None, True, 178.15, 278.15, 0.075, 0.93, -120.0, False,
    ),
    (
        "通用亲核有机锂 DMF 无水甲酰化第一步 (生成 α-氨基锂醇盐 / 排除 t-BuLi / RDKit 推演)",
        "[#6;!$([CX4](C)(C)C):1][Li]>>([#6:1][CH1]([O-])N(C)C.[Li+])",
        {"CN(C)C=O": 1.0}, {}, None, True, 178.15, 278.15, 0.072, 0.92, -62.0, False,
    ),
    (
        "通用 α-氨基锂醇盐遇水水解游离醛 (RLi + DMF 后处理 / RDKit 推演)",
        "([#6:1][CH1]([O-])N(C)C.[Li+])>>[#6:1]C=O",
        {"O": 1.0}, {"CNC": 1.0, "[Li+].[OH-]": 1.0}, None, False, 243.15, 343.15, 0.14, 0.96, -34.0, False,
        {"salt_ok": True, "priority": 250},
    ),
    (
        "通用亲核有机锂对醛低温亲核加成制仲醇锂 (排除非亲核 t-BuLi / RDKit 推演)",
        "[#6;!$([CX4](C)(C)C):1][Li].[#6:2][CH1:3]=[O:4]>>([#6:2][CH1:3]([O-:4])[#6:1].[Li+])",
        {}, {}, None, True, 178.15, 278.15, 0.074, 0.93, -108.0, False,
    ),
    (
        "通用亲核有机锂对酮低温亲核加成制叔醇锂 (排除非亲核 t-BuLi / RDKit 推演)",
        "[#6;!$([CX4](C)(C)C):1][Li].[#6:2][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):3](=[O:4])[#6:5]>>([#6:2][C:3]([O-:4])([#6:5])[#6:1].[Li+])",
        {}, {}, None, True, 178.15, 278.15, 0.072, 0.92, -105.0, False,
    ),
    (
        "通用亲核有机锂与三溴化磷合成叔膦配体 (3 RLi + PBr3 / 排除 t-BuLi / RDKit 推演)",
        "[#6;!$([CX4](C)(C)C):1][Li]>>[#6:1]P([#6:1])[#6:1]",
        {"BrP(Br)Br": 1.0}, {"[Br-].[Li+]": 3.0}, None, True, 185.15, 308.15, 0.074, 0.93, -375.0, False,
        {"sub_coeff": 3.0, "prod_coeff": 1.0},
    ),
    (
        "通用炔基锂 SN2 碘代烷烷基化制内炔 (RDKit 推演)",
        "[#6:1][C:2]#[C:3][Li].[CX4;H3,H2:4]I>>[#6:1][C:2]#[C:3][C:4]",
        {}, {"[I-].[Li+]": 1.0}, None, True, 188.15, 313.15, 0.074, 0.94, -124.0, False,
    ),
    (
        "通用炔基锂 SN2 溴代烷烷基化制内炔 (RDKit 推演)",
        "[#6:1][C:2]#[C:3][Li].[CX4;H3,H2:4]Br>>[#6:1][C:2]#[C:3][C:4]",
        {}, {"[Br-].[Li+]": 1.0}, None, True, 195.15, 323.15, 0.070, 0.92, -120.0, False,
    ),
    (
        "通用炔基锂对环氧化物亲核开环制高炔丙醇锂 (RDKit 推演)",
        "[#6:1][C:2]#[C:3][Li].[CX4:4]1[CX4:5][OX2:6]1>>([#6:1][C:2]#[C:3][C:4][C:5][O-:6].[Li+])",
        {}, {}, None, True, 188.15, 298.15, 0.070, 0.92, -132.0, False,
    ),

    # ---- 16. 光化学 (hν) 与自由基链式反应（覆盖烯丙位、苄位 CH3/CH2/CH、非甲基酮、Birch、Pinacol 偶联） ----
    (
        "通用甲基酮光催化自由基 α-氯代 (hν / RDKit 推演)",
        "[#6:1][C:2](=O)[CH3:3]>>[#6:1][C:2](=O)[CH2:3]Cl",
        {"ClCl": 1.0}, {"Cl": 1.0}, "cat:hv", False, 273.15, 355.15, 0.072, 0.90, -98.0, True,
    ),
    (
        "通用甲基酮光催化自由基 α-溴代 (hν / RDKit 推演)",
        "[#6:1][C:2](=O)[CH3:3]>>[#6:1][C:2](=O)[CH2:3]Br",
        {"BrBr": 1.0}, {"Br": 1.0}, "cat:hv", False, 273.15, 355.15, 0.068, 0.91, -74.0, True,
    ),
    (
        "通用非甲基酮光催化自由基 α-氯代 (hν / RDKit 推演)",
        "[#6:1][C:2](=O)[CH2,CH1:3]>>[#6:1][C:2](=O)[C:3]Cl",
        {"ClCl": 1.0}, {"Cl": 1.0}, "cat:hv", False, 273.15, 355.15, 0.068, 0.89, -94.0, True,
    ),
    (
        "通用非甲基酮光催化自由基 α-溴代 (hν / RDKit 推演)",
        "[#6:1][C:2](=O)[CH2,CH1:3]>>[#6:1][C:2](=O)[C:3]Br",
        {"BrBr": 1.0}, {"Br": 1.0}, "cat:hv", False, 273.15, 355.15, 0.065, 0.90, -70.0, True,
    ),
    (
        "通用苄位光催化自由基氯代 (CH3/CH2/CH / hν / RDKit 推演)",
        "[c:1][CX4;H3,H2,H1:2]>>[c:1][C:2]Cl",
        {"ClCl": 1.0}, {"Cl": 1.0}, "cat:hv", False, 273.15, 375.15, 0.075, 0.92, -102.0, True,
    ),
    (
        "通用苄位光催化/NBS 自由基溴代 (Wohl-Ziegler / CH3/CH2/CH / RDKit 推演)",
        "[c:1][CX4;H3,H2,H1:2]>>[c:1][C:2]Br",
        {"O=C1CCC(=O)N1Br": 1.0}, {"O=C1CCC(=O)N1": 1.0}, "cat:radical", False, 288.15, 368.15, 0.072, 0.93, -84.0, False,
    ),
    (
        "通用烯丙位 NBS 自由基溴代 (Wohl-Ziegler / RDKit 推演)",
        "[#6:1]=[#6:2][CX4;H3,H2,H1:3]>>[#6:1]=[#6:2][C:3]Br",
        {"O=C1CCC(=O)N1Br": 1.0}, {"O=C1CCC(=O)N1": 1.0}, "cat:radical", False, 288.15, 368.15, 0.070, 0.91, -80.0, False,
    ),
    (
        "通用烷烃/环烷烃光催化自由基氯代 (hν / RDKit 推演)",
        "[CX4;H2,H3;!$(C-O);!$(C-N);!$(C=O);!$(C-Cl);!$(C-Br):1]>>[C:1]Cl",
        {"ClCl": 1.0}, {"Cl": 1.0}, "cat:hv", False, 273.15, 375.15, 0.068, 0.88, -104.0, True,
    ),
    (
        "通用烷烃/环烷烃光催化选择性自由基溴代 (hν / RDKit 推演)",
        "[CX4;H1,H2;!$(C-O);!$(C-N);!$(C=O);!$(C-Cl);!$(C-Br):1]>>[C:1]Br",
        {"BrBr": 1.0}, {"Br": 1.0}, "cat:hv", False, 283.15, 385.15, 0.062, 0.91, -52.0, True,
    ),
    (
        "通用芳烃 Birch 液氨碱金属自由基还原 (Na/EtOH/NH3 / RDKit 推演)",
        "[cH1:1]1[c:2][c:3][cH1:4][c:5][c:6]1>>[CH2:1]1[C:2]=[C:3][CH2:4][C:5]=[C:6]1",
        {"[Na]": 2.0, "CCO": 2.0}, {"CC[O-].[Na+]": 2.0}, "N", True, 195.15, 255.15, 0.066, 0.90, -145.0, False,
    ),
    (
        "通用醛酮 Pinacol 自由基还原偶联制邻二醇 (Mg/HCl / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6,#1:3].[#6:4][C;!$(C(O)=O);!$(C(=O)N):5](=O)[#6,#1:6]>>[#6:1][C:2](O)([#6,#1:3])[C:5](O)([#6,#1:6])[#6:4]",
        {"[Mg]": 1.0, "Cl": 2.0}, {"[Mg+2].[Cl-].[Cl-]": 1.0}, None, False, 283.15, 363.15, 0.056, 0.87, -140.0, False,
        {"allow_self": True},
    ),

    # ---- 17. 现代有机合成经典人名反应泛化模板 ----
    (
        "通用伯醇 Swern 低温氧化成醛 (DMSO/(COCl)2/Et3N / RDKit 推演)",
        "[#6:1][CH2:2][OH1]>>[#6:1][CH:2]=O",
        {"CS(C)=O": 1.0, "O=C(Cl)C(=O)Cl": 1.0},
        {"CSC": 1.0, "[C-]#[O+]": 1.0, "O=C=O": 1.0, "Cl": 2.0},
        "CCN(CC)CC", True, 188.15, 253.15, 0.070, 0.94, -132.0, True,
    ),
    (
        "通用仲醇 Swern 低温氧化成酮 (DMSO/(COCl)2/Et3N / RDKit 推演)",
        "[#6:1][CH1:2]([#6:3])[OH1]>>[#6:1][C:2](=O)[#6:3]",
        {"CS(C)=O": 1.0, "O=C(Cl)C(=O)Cl": 1.0},
        {"CSC": 1.0, "[C-]#[O+]": 1.0, "O=C=O": 1.0, "Cl": 2.0},
        "CCN(CC)CC", True, 188.15, 253.15, 0.068, 0.93, -130.0, True,
    ),
    (
        "通用伯醇 TEMPO/NaClO 催化选择性氧化成醛 (RDKit 推演)",
        "[#6:1][CH2:2][OH1]>>[#6:1][CH:2]=O",
        {"[Na+].[O-]Cl": 1.0}, {"[Cl-].[Na+]": 1.0, "O": 1.0},
        "CC1(C)CCCC(C)(C)N1[O]", False, 268.15, 318.15, 0.066, 0.94, -116.0, False,
    ),
    (
        "通用醛 Pinnick 亚氯酸钠温和氧化成羧酸 (RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][C:2](=O)O",
        {"[Na+].[O-][Cl+][O-]": 1.0}, {"[Na+].[O-]Cl": 1.0},
        None, False, 273.15, 323.15, 0.066, 0.94, -106.0, False,
    ),
    (
        "通用酰氯 Rosenmund 催化氢化成醛 (Lindlar / RDKit 推演)",
        "[#6:1][C:2](=O)Cl>>[#6:1][CH:2]=O",
        {"[H][H]": 1.0}, {"Cl": 1.0},
        "Lindlar", True, 333.15, 428.15, 0.058, 0.89, -46.0, True,
    ),
    (
        "通用有机叠氮 Staudinger 三苯基膦还原成伯胺 (RDKit 推演)",
        "[#6:1][N:2]=[N+]=[N-]>>[#6:1][NH2:2]",
        {"c1ccc(P(c2ccccc2)c2ccccc2)cc1": 1.0, "O": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0, "N#N": 1.0},
        None, False, 278.15, 353.15, 0.066, 0.94, -175.0, True,
    ),
    (
        "通用醇 Appel 温和溴代 (PPh3/CBr4 / RDKit 推演)",
        "[CX4:1][OH1]>>[C:1]Br",
        {"c1ccc(P(c2ccccc2)c2ccccc2)cc1": 1.0, "BrC(Br)(Br)Br": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0, "BrC(Br)Br": 1.0},
        None, True, 273.15, 328.15, 0.066, 0.93, -132.0, False,
    ),
    (
        "通用醇 Appel 温和氯代 (PPh3/CCl4 / RDKit 推演)",
        "[CX4:1][OH1]>>[C:1]Cl",
        {"c1ccc(P(c2ccccc2)c2ccccc2)cc1": 1.0, "ClC(Cl)(Cl)Cl": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0, "ClC(Cl)Cl": 1.0},
        None, True, 313.15, 363.15, 0.062, 0.91, -122.0, False,
    ),
    (
        "通用羧酸与胺 DCC 温和缩合成酰胺 (RDKit 推演)",
        "[#6:1][C:2](=O)[OH1].[NX3;H2,H1;!$(NC=O):3][#6:4]>>[#6:1][C:2](=O)[N:3][#6:4]",
        {"C(=NC1CCCCC1)=NC1CCCCC1": 1.0},
        {"O=C(NC1CCCCC1)NC1CCCCC1": 1.0},
        None, True, 273.15, 333.15, 0.066, 0.94, -94.0, False,
    ),
    (
        "通用醇与羧酸 Mitsunobu 光延酯化 (PPh3/DEAD / RDKit 推演)",
        "[CX4:1][OH1].[#6:2][C:3](=O)[OH1]>>[#6:2][C:3](=O)O[C:1]",
        {"c1ccc(P(c2ccccc2)c2ccccc2)cc1": 1.0, "CCOC(=O)N=NC(=O)OCC": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0, "CCOC(=O)NNC(=O)OCC": 1.0},
        None, True, 273.15, 333.15, 0.062, 0.92, -150.0, False,
    ),
    (
        "通用醇与酚 Mitsunobu 光延醚化 (PPh3/DEAD / RDKit 推演)",
        "[CX4:1][OH1].[c:2][OH1]>>[c:2]O[C:1]",
        {"c1ccc(P(c2ccccc2)c2ccccc2)cc1": 1.0, "CCOC(=O)N=NC(=O)OCC": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0, "CCOC(=O)NNC(=O)OCC": 1.0},
        None, True, 273.15, 333.15, 0.060, 0.91, -146.0, False,
    ),
    (
        "通用 N-Boc 氨基甲酸酯 TFA 酸解脱保护 (RDKit 推演)",
        "[#6:1][NH1:2]C(=O)OC(C)(C)C>>[#6:1][NH2:2]",
        {}, {"C=C(C)C": 1.0, "O=C=O": 1.0},
        "O=C(O)C(F)(F)F", False, 273.15, 338.15, 0.070, 0.95, -42.0, True,
    ),
    (
        "通用羧酸 Hell-Volhard-Zelinsky (HVZ) α-溴代 (RDKit 推演)",
        "[CX4;H2,H3:1][C:2](=O)[OH1]>>[C:1](Br)[C:2](=O)O",
        {"BrBr": 1.0}, {"Br": 1.0},
        "BrP(Br)Br", True, 343.15, 403.15, 0.056, 0.90, -68.0, True,
    ),
    (
        "通用醛 Henry 硝基羟醛缩合 (硝基甲烷 / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2](O)C[N+](=O)[O-]",
        {"C[N+](=O)[O-]": 1.0}, {},
        "base:mild", False, 273.15, 333.15, 0.054, 0.88, -32.0, False,
    ),
    (
        "通用醛 HWE 烯化制 α,β-不饱和乙酯 (NaH / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=CC(=O)OCC",
        {"CCOC(=O)CP(=O)(OCC)OCC": 1.0, "[Na+].[H-]": 1.0},
        {"CCOP(=O)([O-])OCC.[Na+]": 1.0, "[H][H]": 1.0},
        None, True, 263.15, 343.15, 0.064, 0.92, -108.0, True,
    ),
    (
        "通用酮 HWE 烯化制 α,β-不饱和乙酯 (NaH / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][C:2]([#6:3])=CC(=O)OCC",
        {"CCOC(=O)CP(=O)(OCC)OCC": 1.0, "[Na+].[H-]": 1.0},
        {"CCOP(=O)([O-])OCC.[Na+]": 1.0, "[H][H]": 1.0},
        None, True, 263.15, 343.15, 0.062, 0.90, -106.0, True,
    ),
    (
        "通用醛 Corey-Chaykovsky 环氧化 (Me3SI/NaH / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH1:2]1CO1",
        {"C[S+](C)C.[I-]": 1.0, "[Na+].[H-]": 1.0},
        {"CSC": 1.0, "[I-].[Na+]": 1.0, "[H][H]": 1.0},
        None, True, 268.15, 338.15, 0.060, 0.90, -104.0, True,
    ),
    (
        "通用醛/酮 McMurry 低价钛还原自偶联制烯烃 (TiCl4/Zn / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3].[#6:4][C;!$(C(O)=O);!$(C(=O)N):5](=O)[#6:6]>>[#6:1][C:2]([#6:3])=[C:5]([#6:4])[#6:6]",
        {"[Cl][Ti]([Cl])([Cl])[Cl]": 1.0, "[Zn]": 2.0},
        {"[O]=[Ti]=[O]": 1.0, "Cl[Zn]Cl": 2.0},
        None, True, 323.15, 388.15, 0.052, 0.89, -188.0, False,
        {"allow_self": True},
    ),
    (
        "通用烯烃 Simmons-Smith 环丙烷化 (CH2I2/Zn / RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C[C:2]1",
        {"ICI": 1.0, "[Zn]": 1.0}, {"[I][Zn][I]": 1.0},
        None, True, 258.15, 348.15, 0.056, 0.90, -142.0, False,
    ),
    (
        "通用烯烃 Upjohn OsO4/H2O2 顺式双羟化制邻二醇 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1](O)[C:2](O)",
        {"OO": 1.0}, {},
        "[O]=[Os](=[O])(=[O])=[O]", False, 273.15, 328.15, 0.060, 0.92, -150.0, False,
    ),
    (
        "通用叔醇 Ritter 乙腈胺化制乙酰胺 (RDKit 推演)",
        "[CX4;H0:1][OH1]>>[C:1]NC(=O)C",
        {"CC#N": 1.0}, {},
        "acid:general", False, 293.15, 358.15, 0.056, 0.89, -74.0, False,
    ),

    # ---- 18. Wittig 磷叶立德烯化通用模板 ----
    (
        "通用醛 Wittig 亚甲基化 (Ph3P=CH2 / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=C",
        {"C=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, True, 188.15, 358.15, 0.072, 0.93, -145.0, False,
    ),
    (
        "通用酮 Wittig 亚甲基化 (Ph3P=CH2 / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][C:2]([#6:3])=C",
        {"C=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, True, 188.15, 358.15, 0.070, 0.92, -140.0, False,
    ),
    (
        "通用醛 Wittig 亚甲基化 (Et3P=CH2 / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=C",
        {"C=P(CC)(CC)CC": 1.0}, {"CCP(=O)(CC)CC": 1.0},
        None, True, 188.15, 358.15, 0.074, 0.92, -148.0, False,
    ),
    (
        "通用酮 Wittig 亚甲基化 (Et3P=CH2 / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][C:2]([#6:3])=C",
        {"C=P(CC)(CC)CC": 1.0}, {"CCP(=O)(CC)CC": 1.0},
        None, True, 188.15, 358.15, 0.072, 0.91, -144.0, False,
    ),
    (
        "通用醛 Wittig 亚乙基化 (Ph3P=CHMe / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=CC",
        {"CC=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, True, 188.15, 358.15, 0.070, 0.92, -142.0, False,
    ),
    (
        "通用酮 Wittig 亚乙基化 (Ph3P=CHMe / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][C:2]([#6:3])=CC",
        {"CC=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, True, 188.15, 358.15, 0.068, 0.91, -138.0, False,
    ),
    (
        "通用醛 Wittig 亚苄基化 (Ph3P=CHPh / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=Cc1ccccc1",
        {"C(c1ccccc1)=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, True, 188.15, 358.15, 0.070, 0.93, -146.0, False,
    ),
    (
        "通用酮 Wittig 亚苄基化 (Ph3P=CHPh / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][C:2]([#6:3])=Cc1ccccc1",
        {"C(c1ccccc1)=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, True, 188.15, 358.15, 0.068, 0.91, -140.0, False,
    ),
    (
        "通用醛稳定型 Wittig 烯化制 α,β-不饱和酯 (Ph3P=CHCOOEt / RDKit 推演)",
        "[#6:1][CH1:2]=O>>[#6:1][CH:2]=CC(=O)OCC",
        {"CCOC(=O)C=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, False, 293.15, 393.15, 0.064, 0.94, -136.0, False,
    ),
    (
        "通用酮稳定型 Wittig 烯化制 α,β-不饱和酯 (Ph3P=CHCOOEt / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N):2](=O)[#6:3]>>[#6:1][C:2]([#6:3])=CC(=O)OCC",
        {"CCOC(=O)C=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        {"O=P(c1ccccc1)(c1ccccc1)c1ccccc1": 1.0},
        None, False, 298.15, 398.15, 0.060, 0.91, -130.0, False,
    ),

    # ---- 19. 硼的卤化物 (BF3/BCl3/BBr3/BI3) 脱醚、硼化与硼氢化（精确 3:1 计量！） ----
    (
        "通用芳基甲醚三溴化硼 (BBr3) 选择性脱甲基成酚 (3:1 / RDKit 推演)",
        "[c:1]O[CH3]>>[c:1]O",
        {"BrB(Br)Br": 1.0, "O": 3.0}, {"CBr": 3.0, "OB(O)O": 1.0},
        None, False, 195.15, 343.15, 0.070, 0.94, -186.0, True,
        {"sub_coeff": 3.0},
    ),
    (
        "通用芳基甲醚三碘化硼 (BI3) 强力脱甲基成酚 (3:1 / RDKit 推演)",
        "[c:1]O[CH3]>>[c:1]O",
        {"IB(I)I": 1.0, "O": 3.0}, {"CI": 3.0, "OB(O)O": 1.0},
        None, False, 195.15, 333.15, 0.076, 0.95, -198.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用苄基芳醚三氯化硼 (BCl3) 低温选择性脱 Bn 保护成酚 (3:1 / RDKit 推演)",
        "[c:1]O[CH2]c2ccccc2>>[c:1]O",
        {"ClB(Cl)Cl": 1.0, "O": 3.0}, {"ClCc1ccccc1": 3.0, "OB(O)O": 1.0},
        None, False, 195.15, 303.15, 0.074, 0.94, -174.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用芳基锂与硼酸三甲酯低温无水硼化第一步 (生成芳基硼酸酯锂 / RDKit 推演)",
        "[c:1][Li]>>([c:1][B-](OC)(OC)OC.[Li+])",
        {"COB(OC)OC": 1.0}, {},
        None, True, 188.15, 303.15, 0.076, 0.94, -76.0, False,
    ),
    (
        "通用芳基三甲氧基硼酸锂遇水水解游离芳硼酸 (ArLi 硼化后处理 / RDKit 推演)",
        "([c:1][B-](OC)(OC)OC.[Li+])>>[c:1]B(O)O",
        {"O": 3.0}, {"CO": 3.0, "[Li+].[OH-]": 1.0},
        None, False, 253.15, 353.15, 0.14, 0.97, -76.0, False,
        {"salt_ok": True, "priority": 250},
    ),
    (
        "通用端烯 BH3·THF 硼氢化-氧化反马氏制伯醇 (3:1 / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3]O",
        {"[BH3-][O+]1CCCC1": 1.0, "OO": 3.0}, {"OB(O)O": 1.0, "C1CCOC1": 1.0},
        "base:strong", False, 263.15, 343.15, 0.072, 0.94, -345.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用端烯 BH3·OEt2 硼氢化-氧化反马氏制伯醇 (3:1 / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3]O",
        {"[BH3-][O+](CC)CC": 1.0, "OO": 3.0}, {"OB(O)O": 1.0, "CCOCC": 1.0},
        "base:strong", False, 263.15, 338.15, 0.072, 0.93, -354.0, False,
        {"sub_coeff": 3.0},
    ),
    (
        "通用端烯 BH3·THF 无水硼氢化 (反马氏制烷基硼烷 / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3][BH2]",
        {"[BH3-][O+]1CCCC1": 1.0}, {"C1CCOC1": 1.0},
        None, True, 263.15, 343.15, 0.070, 0.94, -125.0, False,
    ),
    (
        "通用端烯 BH3·OEt2 无水硼氢化 (反马氏制烷基硼烷 / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3][BH2]",
        {"[BH3-][O+](CC)CC": 1.0}, {"CCOCC": 1.0},
        None, True, 263.15, 333.15, 0.068, 0.93, -122.0, False,
    ),
    (
        "通用端烯 BH3·DMS 无水硼氢化 (反马氏制烷基硼烷 / RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3][BH2]",
        {"[BH3-][S+](C)C": 1.0}, {"CSC": 1.0},
        None, True, 273.15, 348.15, 0.062, 0.92, -118.0, False,
    ),
    (
        "通用端烯乙硼烷 (B2H6) 无水硼氢化制烷基硼烷 (RDKit 推演)",
        "[#6:1][CH1:2]=[CH2:3]>>[#6:1][CH2:2][CH2:3][BH2]",
        {"B.B": 0.5}, {},
        None, True, 253.15, 343.15, 0.072, 0.94, -135.0, False,
    ),
    (
        "通用内烯/环烯 BH3·THF 无水硼氢化制烷基硼烷 (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2][BH2]",
        {"[BH3-][O+]1CCCC1": 1.0}, {"C1CCOC1": 1.0},
        None, True, 263.15, 343.15, 0.066, 0.93, -120.0, False,
        {"regio": ("anti_markovnikov", 2)},
    ),
    (
        "通用内烯/环烯 BH3·OEt2 无水硼氢化制烷基硼烷 (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2][BH2]",
        {"[BH3-][O+](CC)CC": 1.0}, {"CCOCC": 1.0},
        None, True, 263.15, 338.15, 0.066, 0.93, -118.0, False,
        {"regio": ("anti_markovnikov", 2)},
    ),
    (
        "通用内烯/环烯 BH3·DMS 无水硼氢化制烷基硼烷 (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2][BH2]",
        {"[BH3-][S+](C)C": 1.0}, {"CSC": 1.0},
        None, True, 273.15, 348.15, 0.062, 0.92, -114.0, False,
        {"regio": ("anti_markovnikov", 2)},
    ),
    (
        "通用内烯/环烯乙硼烷 (B2H6) 无水硼氢化制烷基硼烷 (RDKit 推演)",
        "[CX3;H1,H0:1]=[CX3;H1,H0:2]>>[C:1][C:2][BH2]",
        {"B.B": 0.5}, {},
        None, True, 253.15, 343.15, 0.070, 0.93, -130.0, False,
        {"regio": ("anti_markovnikov", 2)},
    ),
    (
        "通用烷基硼烷碱性 H2O2 氧化水解制醇 (R-BH2 + 3 H2O2 / RDKit 推演)",
        "[#6:1][BH2]>>[#6:1]O",
        {"OO": 3.0}, {"OB(O)O": 1.0, "O": 2.0},
        "base:strong", False, 273.15, 343.15, 0.072, 0.95, -210.0, False,
    ),
    (
        "通用羧酸 BH3·THF 高选择性无水还原第一步 (生成烷氧基羟基硼烷 / RDKit 推演)",
        "[#6:1][C:2](=O)[OH1]>>[#6:1][CH2:2]O[BH1]O",
        {"[BH3-][O+]1CCCC1": 1.0}, {"C1CCOC1": 1.0},
        None, True, 263.15, 348.15, 0.074, 0.95, -96.0, False,
        {"priority": 260},
    ),
    (
        "通用羧酸 BH3·OEt2 高选择性无水还原第一步 (生成烷氧基羟基硼烷 / RDKit 推演)",
        "[#6:1][C:2](=O)[OH1]>>[#6:1][CH2:2]O[BH1]O",
        {"[BH3-][O+](CC)CC": 1.0}, {"CCOCC": 1.0},
        None, True, 263.15, 338.15, 0.074, 0.94, -98.0, False,
        {"priority": 260},
    ),
    (
        "通用烷氧基羟基硼烷遇水水解游离伯醇 (BH3 羧酸还原后处理 / RDKit 推演)",
        "[#6:1][CH2:2]O[BH1]O>>[#6:1][CH2:2]O",
        {"O": 2.0}, {"OB(O)O": 1.0, "[H][H]": 1.0},
        None, False, 253.15, 358.15, 0.14, 0.97, -69.0, True,
        {"priority": 255},
    ),
    (
        "通用酰胺 BH3·THF 还原成胺 (RDKit 推演)",
        "[#6:1][C:2](=O)[NX3:3]>>[#6:1][CH2:2][N:3]",
        {"[BH3-][O+]1CCCC1": 1.0, "O": 2.0}, {"OB(O)O": 1.0, "C1CCOC1": 1.0, "[H][H]": 1.0},
        None, False, 293.15, 358.15, 0.068, 0.93, -152.0, True,
    ),
    (
        "通用有机腈 BH3·THF 还原成伯胺 (RDKit 推演)",
        "[#6:1][C:2]#[N:3]>>[#6:1][CH2:2][NH2:3]",
        {"[BH3-][O+]1CCCC1": 1.0, "O": 3.0}, {"OB(O)O": 1.0, "C1CCOC1": 1.0, "[H][H]": 1.0},
        None, False, 293.15, 358.15, 0.068, 0.93, -160.0, True,
    ),

    # ---- 20. 缩硫醛 / 缩硫酮保护与 Corey-Seebach 极性反转 (Umpolung) ----
    (
        "通用醛酮 1,2-乙二硫醇缩硫保护制 1,3-二硫戊环 (RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):1]=O>>[C:1]1SCCS1",
        {"SCCS": 1.0}, {"O": 1.0},
        "acid:thioacetal", False, 273.15, 363.15, 0.068, 0.93, -46.0, False,
    ),
    (
        "通用醛酮 1,3-丙二硫醇缩硫保护制 1,3-二噻烷 (Corey-Seebach / RDKit 推演)",
        "[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):1]=O>>[C:1]1SCCCS1",
        {"SCCCS": 1.0}, {"O": 1.0},
        "acid:thioacetal", False, 273.15, 363.15, 0.070, 0.94, -48.0, False,
    ),
    (
        "通用缩硫醛 n-BuLi 低温拔氢制 2-锂代缩硫醛亲核体 (Corey-Seebach / RDKit 推演)",
        "[#6;R;H1,H2:1]([SX2;R:2])[SX2;R:3]>>[#6:1]([Li])([S:2])[S:3]",
        {"[Li][CH2]CCC": 1.0}, {"CCCC": 1.0},
        None, True, 188.15, 278.15, 0.075, 0.95, -95.0, True,
    ),
    (
        "通用缩硫醛 t-BuLi 低温拔氢制 2-锂代缩硫醛亲核体 (Corey-Seebach / RDKit 推演)",
        "[#6;R;H1,H2:1]([SX2;R:2])[SX2;R:3]>>[#6:1]([Li])([S:2])[S:3]",
        {"[Li][C](C)(C)C": 1.0}, {"CC(C)C": 1.0},
        None, True, 188.15, 268.15, 0.078, 0.95, -102.0, True,
    ),
    (
        "通用缩硫醛 s-BuLi 低温拔氢制 2-锂代缩硫醛亲核体 (Corey-Seebach / RDKit 推演)",
        "[#6;R;H1,H2:1]([SX2;R:2])[SX2;R:3]>>[#6:1]([Li])([S:2])[S:3]",
        {"[Li][CH](C)CC": 1.0}, {"CCCC": 1.0},
        None, True, 188.15, 273.15, 0.076, 0.95, -98.0, True,
    ),
    (
        "通用 2-芳基缩硫醛 LDA 低温拔氢制 2-锂代缩硫醛 (pKa~29 / 普通缩硫醛须用丁基锂 / RDKit 推演)",
        "[#6;R;H1:1]([c])([SX2;R:2])[SX2;R:3]>>[#6:1]([Li])([S:2])[S:3]",
        {"CC(C)[N-]C(C)C.[Li+]": 1.0}, {"CC(C)NC(C)C": 1.0},
        None, True, 188.15, 283.15, 0.068, 0.90, -78.0, False,
    ),
    (
        "通用 2-锂代缩硫醛极性反转 SN2 碘代烷烷基化 (Corey-Seebach / RDKit 推演)",
        "[#6;R:1]([Li])([SX2;R:2])[SX2;R:3].[CX4;H1,H2,H3:4]I>>[#6:1]([C:4])([S:2])[S:3]",
        {}, {"[I-].[Li+]": 1.0}, None, True, 188.15, 298.15, 0.076, 0.95, -126.0, False,
    ),
    (
        "通用 2-锂代缩硫醛极性反转 SN2 溴代烷烷基化 (Corey-Seebach / RDKit 推演)",
        "[#6;R:1]([Li])([SX2;R:2])[SX2;R:3].[CX4;H1,H2,H3:4]Br>>[#6:1]([C:4])([S:2])[S:3]",
        {}, {"[Br-].[Li+]": 1.0}, None, True, 188.15, 298.15, 0.074, 0.94, -122.0, False,
    ),
    (
        "通用 2-锂代缩硫醛极性反转 SN2 氯代烷烷基化 (Corey-Seebach / RDKit 推演)",
        "[#6;R:1]([Li])([SX2;R:2])[SX2;R:3].[CX4;H1,H2,H3:4]Cl>>[#6:1]([C:4])([S:2])[S:3]",
        {}, {"[Cl-].[Li+]": 1.0}, None, True, 195.15, 303.15, 0.068, 0.91, -118.0, False,
    ),
    (
        "通用 2-锂代缩硫醛极性反转无水亲核加成醛酮 (生成锂醇盐 / Corey-Seebach / RDKit 推演)",
        "[#6;R:1]([Li])([SX2;R:2])[SX2;R:3].[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):4]=[O:5]>>([#6:1]([C:4][O-:5])([S:2])[S:3].[Li+])",
        {}, {}, None, True, 188.15, 298.15, 0.074, 0.94, -104.0, False,
    ),
    (
        "通用 2-锂代缩硫醛极性反转无水环氧化物开环 (生成锂醇盐 / Corey-Seebach / RDKit 推演)",
        "[#6;R:1]([Li])([SX2;R:2])[SX2;R:3].[CX4:4]1[CX4:5][OX2:6]1>>([#6:1]([C:4][C:5][O-:6])([S:2])[S:3].[Li+])",
        {}, {}, None, True, 188.15, 293.15, 0.072, 0.93, -112.0, False,
        {"regio": ("less_substituted", 4)},
    ),
    (
        "通用 1,3-二硫戊环缩硫醛/缩硫酮 I2/H2O 脱保护再生羰基 (RDKit 推演)",
        "[#6:1]1[SX2][CH2][CH2][SX2]1>>[#6:1]=O",
        {"O": 1.0}, {"SCCS": 1.0}, "II", False, 288.15, 363.15, 0.062, 0.91, 42.0, False,
    ),
    (
        "通用 1,3-二噻烷缩硫醛/缩硫酮 I2/H2O 脱保护再生羰基 (Corey-Seebach / RDKit 推演)",
        "[#6:1]1[SX2][CH2][CH2][CH2][SX2]1>>[#6:1]=O",
        {"O": 1.0}, {"SCCCS": 1.0}, "II", False, 288.15, 363.15, 0.064, 0.92, 42.0, False,
    ),
    (
        "通用 1,3-二硫戊环缩硫醛/缩硫酮 Hg(OAc)2/H2O 脱保护再生羰基 (RDKit 推演)",
        "[#6:1]1[SX2][CH2][CH2][SX2]1>>[#6:1]=O",
        {"O": 1.0}, {"SCCS": 1.0}, "CC(=O)[O][Hg][O]C(C)=O", False, 293.15, 363.15, 0.066, 0.93, 42.0, False,
    ),
    (
        "通用 1,3-二噻烷缩硫醛/缩硫酮 Hg(OAc)2/H2O 脱保护再生羰基 (Corey-Seebach / RDKit 推演)",
        "[#6:1]1[SX2][CH2][CH2][CH2][SX2]1>>[#6:1]=O",
        {"O": 1.0}, {"SCCCS": 1.0}, "CC(=O)[O][Hg][O]C(C)=O", False, 293.15, 363.15, 0.068, 0.94, 42.0, False,
    ),
    (
        "通用 1,3-二硫戊环 Mozingo Raney Ni 脱硫还原成烷烃 (RDKit 推演)",
        "[#6:1]1[SX2][CH2][CH2][SX2]1>>[#6:1]",
        {"[H][H]": 4.0}, {"CC": 1.0, "S": 2.0}, "Raney Ni", False, 308.15, 383.15, 0.060, 0.92, -162.0, True,
    ),
    (
        "通用 1,3-二噻烷 Mozingo Raney Ni 脱硫还原成烷烃 (RDKit 推演)",
        "[#6:1]1[SX2][CH2][CH2][CH2][SX2]1>>[#6:1]",
        {"[H][H]": 4.0}, {"CCC": 1.0, "S": 2.0}, "Raney Ni", False, 308.15, 383.15, 0.060, 0.92, -165.0, True,
    ),

    # ---- 20A. 卡宾 (Carbene) 与类卡宾的通用反应（强放热低温环丙烷化、环丙烯化、O-H 插入、异腈、Reimer-Tiemann、丙二烯重排） ----
    (
        "通用烯烃与二氯卡宾 (:CCl2) [2+1] 环加成制 1,1-二氯环丙烷 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Cl)(Cl)[C:2]1",
        {"Cl[C]Cl": 1.0}, {}, None, False, 195.15, 323.15, 0.095, 0.93, -162.0, False,
    ),
    (
        "通用烯烃与二溴卡宾 (:CBr2) [2+1] 环加成制 1,1-二溴环丙烷 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Br)(Br)[C:2]1",
        {"Br[C]Br": 1.0}, {}, None, False, 195.15, 323.15, 0.092, 0.92, -158.0, False,
    ),
    (
        "通用烯烃与亚甲基卡宾 (:CH2) [2+1] 环加成制环丙烷 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C[C:2]1",
        {"[CH2]": 1.0}, {}, None, False, 195.15, 318.15, 0.098, 0.92, -182.0, False,
    ),
    (
        "通用烯烃与乙氧羰基卡宾 (:CHCOOEt) [2+1] 环加成制环丙烷甲酸乙酯 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(C(=O)OCC)[C:2]1",
        {"[CH]C(=O)OCC": 1.0}, {}, None, False, 195.15, 338.15, 0.090, 0.93, -165.0, False,
    ),
    (
        "通用烯烃与 Simmons-Smith 锌类卡宾 (ICH2ZnI) 环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C[C:2]1",
        {"I[CH2][Zn][I]": 1.0}, {"[I][Zn][I]": 1.0}, None, True, 258.15, 343.15, 0.082, 0.93, -136.0, False,
    ),
    (
        "通用烯烃氯仿/叔丁醇钾二氯卡宾一锅环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Cl)(Cl)[C:2]1",
        {"ClC(Cl)Cl": 1.0, "CC(C)(C)[O-].[K+]": 1.0}, {"CC(C)(C)O": 1.0, "[Cl-].[K+]": 1.0},
        None, True, 195.15, 313.15, 0.072, 0.91, -220.0, False,
    ),
    (
        "通用烯烃氯仿/NaOH 相转移二氯卡宾一锅环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Cl)(Cl)[C:2]1",
        {"ClC(Cl)Cl": 1.0, "[Na+].[OH-]": 1.0}, {"O": 1.0, "[Cl-].[Na+]": 1.0},
        None, False, 195.15, 328.15, 0.068, 0.89, -210.0, False,
    ),
    (
        "通用烯烃氯仿/KOH 相转移二氯卡宾一锅环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Cl)(Cl)[C:2]1",
        {"ClC(Cl)Cl": 1.0, "[K+].[OH-]": 1.0}, {"O": 1.0, "[Cl-].[K+]": 1.0},
        None, False, 195.15, 328.15, 0.068, 0.89, -210.0, False,
    ),
    (
        "通用烯烃溴仿/NaOH 相转移二溴卡宾一锅环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Br)(Br)[C:2]1",
        {"BrC(Br)Br": 1.0, "[Na+].[OH-]": 1.0}, {"O": 1.0, "[Br-].[Na+]": 1.0},
        None, False, 195.15, 328.15, 0.065, 0.88, -206.0, False,
    ),
    (
        "通用烯烃溴仿/KOH 相转移二溴卡宾一锅环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Br)(Br)[C:2]1",
        {"BrC(Br)Br": 1.0, "[K+].[OH-]": 1.0}, {"O": 1.0, "[Br-].[K+]": 1.0},
        None, False, 195.15, 328.15, 0.065, 0.88, -206.0, False,
    ),
    (
        "通用烯烃溴仿/叔丁醇钾二溴卡宾一锅环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(Br)(Br)[C:2]1",
        {"BrC(Br)Br": 1.0, "CC(C)(C)[O-].[K+]": 1.0}, {"CC(C)(C)O": 1.0, "[Br-].[K+]": 1.0},
        None, True, 195.15, 313.15, 0.070, 0.90, -214.0, False,
    ),
    (
        "通用烯烃重氮甲烷催化/光解卡宾环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C[C:2]1",
        {"C=[N+]=[N-]": 1.0}, {"N#N": 1.0},
        "cat:carbene", False, 195.15, 318.15, 0.076, 0.91, -205.0, True,
    ),
    (
        "通用烯烃重氮乙酸乙酯催化卡宾环丙烷化 (RDKit 推演)",
        "[CX3:1]=[CX3:2]>>[C:1]1C(C(=O)OCC)[C:2]1",
        {"CCOC(=O)C=[N+]=[N-]": 1.0}, {"N#N": 1.0},
        "cat:carbene", False, 253.15, 353.15, 0.072, 0.92, -188.0, True,
    ),
    (
        "通用炔烃与二氯卡宾 (:CCl2) [2+1] 环加成制 3,3-二氯环丙烯 (RDKit 推演)",
        "[CX2:1]#[CX2:2]>>[C:1]1=[C:2]C(Cl)(Cl)1",
        {"Cl[C]Cl": 1.0}, {}, None, False, 195.15, 323.15, 0.082, 0.88, -148.0, False,
    ),
    (
        "通用炔烃与乙氧羰基卡宾 (:CHCOOEt) [2+1] 环加成制环丙烯甲酸乙酯 (RDKit 推演)",
        "[CX2:1]#[CX2:2]>>[C:1]1=[C:2]C(C(=O)OCC)1",
        {"[CH]C(=O)OCC": 1.0}, {}, None, False, 263.15, 383.15, 0.080, 0.89, -130.0, False,
    ),
    (
        "通用羧酸重氮甲烷温和定量甲酯化 (RCOOH + CH2N2 / RDKit 推演)",
        "[C:1](=[O:2])[OH1]>>[C:1](=[O:2])OC",
        {"C=[N+]=[N-]": 1.0}, {"N#N": 1.0},
        None, False, 263.15, 323.15, 0.095, 0.98, -145.0, True,
    ),
    (
        "通用酚类重氮甲烷 O-甲基化制芳甲醚 (ArOH + CH2N2 / RDKit 推演)",
        "[c:1][OH1]>>[c:1]OC",
        {"C=[N+]=[N-]": 1.0}, {"N#N": 1.0},
        None, False, 263.15, 323.15, 0.080, 0.94, -138.0, True,
    ),
    (
        "通用醇与乙氧羰基卡宾 O-H 插入制 α-烷氧基乙酸乙酯 (RDKit 推演)",
        "[CX4:1][OH1:2]>>[C:1][O:2]CC(=O)OCC",
        {"[CH]C(=O)OCC": 1.0}, {}, None, False, 273.15, 378.15, 0.075, 0.90, -134.0, False,
    ),
    (
        "通用伯胺与二氯卡宾 (:CCl2) Hofmann 异腈合成 (RDKit 推演)",
        "[#6;!$(C=O):1][NH2:2]>>[#6:1][N+:2]#[C-]",
        {"Cl[C]Cl": 1.0, "[Na+].[OH-]": 2.0}, {"[Cl-].[Na+]": 2.0, "O": 2.0},
        None, False, 293.15, 373.15, 0.085, 0.89, -128.0, False,
    ),
    (
        "通用伯胺氯仿/NaOH Hofmann 异腈合成 (Carbylamine / RDKit 推演)",
        "[#6;!$(C=O):1][NH2:2]>>[#6:1][N+:2]#[C-]",
        {"ClC(Cl)Cl": 1.0, "[Na+].[OH-]": 3.0}, {"[Cl-].[Na+]": 3.0, "O": 3.0},
        None, False, 313.15, 378.15, 0.068, 0.87, -142.0, False,
    ),
    (
        "通用伯胺氯仿/KOH Hofmann 异腈合成 (Carbylamine / RDKit 推演)",
        "[#6;!$(C=O):1][NH2:2]>>[#6:1][N+:2]#[C-]",
        {"ClC(Cl)Cl": 1.0, "[K+].[OH-]": 3.0}, {"[Cl-].[K+]": 3.0, "O": 3.0},
        None, False, 313.15, 378.15, 0.068, 0.87, -142.0, False,
    ),
    (
        "通用酚类与二氯卡宾 (:CCl2) Reimer-Tiemann 邻位甲酰化 (RDKit 推演)",
        "[c:1]([OH1])[cH1:2]>>[c:1](O)[c:2]C=O",
        {"Cl[C]Cl": 1.0, "[Na+].[OH-]": 2.0}, {"[Cl-].[Na+]": 2.0, "O": 1.0},
        None, False, 313.15, 378.15, 0.080, 0.86, -118.0, False,
    ),
    (
        "通用 1,1-二氯环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (t-BuLi 2 eq / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Cl)(Cl)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][C](C)(C)C": 2.0}, {"[Cl-].[Li+]": 2.0, "C=C(C)C": 1.0, "CC(C)C": 1.0},
        None, True, 178.15, 288.15, 0.076, 0.91, -155.0, True,
        {"priority": 280},
    ),
    (
        "通用 1,1-二溴环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (t-BuLi 2 eq / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Br)(Br)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][C](C)(C)C": 2.0}, {"[Br-].[Li+]": 2.0, "C=C(C)C": 1.0, "CC(C)C": 1.0},
        None, True, 178.15, 288.15, 0.078, 0.93, -162.0, True,
        {"priority": 280},
    ),
    (
        "通用 1,1-二氯环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (MeLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Cl)(Cl)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][CH3]": 1.0}, {"CCl": 1.0, "[Cl-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.070, 0.89, -110.0, True,
        {"priority": 280},
    ),
    (
        "通用 1,1-二溴环丙烷 Doering-Moore-Skattebøl 卡宾重排制丙二烯 (MeLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Br)(Br)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][CH3]": 1.0}, {"CBr": 1.0, "[Br-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.072, 0.90, -116.0, True,
        {"priority": 280},
    ),
    (
        "通用 1,1-二氯环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (n-BuLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Cl)(Cl)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][CH2]CCC": 1.0}, {"CCCCCl": 1.0, "[Cl-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.068, 0.88, -108.0, False,
        {"priority": 280},
    ),
    (
        "通用 1,1-二溴环丙烷 Doering-Moore-Skattebøl 卡宾重排制丙二烯 (n-BuLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Br)(Br)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][CH2]CCC": 1.0}, {"CCCCBr": 1.0, "[Br-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.070, 0.89, -114.0, False,
        {"priority": 280},
    ),
    (
        "通用 1,1-二氯环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (s-BuLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Cl)(Cl)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][CH](C)CC": 1.0}, {"CCC(C)Cl": 1.0, "[Cl-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.068, 0.88, -108.0, False,
        {"priority": 280},
    ),
    (
        "通用 1,1-二溴环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (s-BuLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Br)(Br)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][CH](C)CC": 1.0}, {"CCC(C)Br": 1.0, "[Br-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.070, 0.89, -114.0, False,
        {"priority": 280},
    ),
    (
        "通用 1,1-二氯环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (PhLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Cl)(Cl)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][c]1ccccc1": 1.0}, {"Clc1ccccc1": 1.0, "[Cl-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.066, 0.87, -104.0, False,
        {"priority": 280},
    ),
    (
        "通用 1,1-二溴环丙烷 Doering-Moore-Skattebøl 卡宾开环重排制丙二烯 (PhLi / RDKit 推演)",
        "[CX4;R:1]1[CX4;R:2][C;R:3](Br)(Br)1>>[C:1]=[C:3]=[C:2]",
        {"[Li][c]1ccccc1": 1.0}, {"Brc1ccccc1": 1.0, "[Br-].[Li+]": 1.0},
        None, True, 178.15, 288.15, 0.068, 0.88, -110.0, False,
        {"priority": 280},
    ),

    (
        "通用烯醇负离子 Michael 1,4-共轭加成 (Robinson 环合第一步 / RDKit 推演)",
        "([CX3:1]=[CX3:2][O-:3].[Na+]).[CH2,CH1:4]=[CH1,CH0:5][C:6](=[O:7])>>([C:1]([C:4][C:5]=[C:6][O-:7])[C:2](=[O+0:3]).[Na+])",
        {}, {}, None, True, 203.15, 353.15, 0.074, 0.92, -88.0, False,
        {"salt_ok": True, "priority": 280},
    ),
    (
        "通用烯醇负离子 Michael 1,4-共轭加成 (Li 烯醇盐 / Robinson 环合第一步 / RDKit 推演)",
        "([CX3:1]=[CX3:2][O-:3].[Li+]).[CH2,CH1:4]=[CH1,CH0:5][C:6](=[O:7])>>([C:1]([C:4][C:5]=[C:6][O-:7])[C:2](=[O+0:3]).[Li+])",
        {}, {}, None, True, 195.15, 343.15, 0.074, 0.92, -88.0, False,
        {"salt_ok": True, "priority": 280},
    ),
    (
        "通用烯醇负离子 Michael 1,4-共轭加成 (K 烯醇盐 / Robinson 环合第一步 / RDKit 推演)",
        "([CX3:1]=[CX3:2][O-:3].[K+]).[CH2,CH1:4]=[CH1,CH0:5][C:6](=[O:7])>>([C:1]([C:4][C:5]=[C:6][O-:7])[C:2](=[O+0:3]).[K+])",
        {}, {}, None, True, 203.15, 353.15, 0.074, 0.92, -88.0, False,
        {"salt_ok": True, "priority": 280},
    ),
    # ---- 20C. 复杂多步串级与高阶有机合成通用机理（Ziegler-Hafner 薁、全通用 Wittig、环氧化物开环、Claisen/Dieckmann、热脱羧、杂环合成与苯炔） ----
    (
        "Ziegler-Hafner 薁合成 Step 2：富烯多烯胺高温 10π 电环化关环消去胺制薁 (Azulene / RDKit 推演)",
        "[#6:7][NH1:1][CH1:6]=[C:5][C:4]=[C:3][CH1:2]=[C:8]2[CH1:9]=[CH1:10][CH1:11]=[CH1:12]2>>[c:6]1[c:5][c:4][c:3][c:2][c:8]2[c:9][c:10][c:11][c:12]21.[#6:7][NH2:1]",
        {}, {}, None, True, 423.15, 553.15, 0.068, 0.91, -48.0, True,
    ),
    (
        "通用吡啶类 N-烷基化制吡啶鎓碘盐 (R-I / RDKit 推演)",
        "[n;X2;H0:1].[CX4;H3,H2:2]I>>([n+:1][C:2].[I-])",
        {}, {}, None, False, 273.15, 383.15, 0.072, 0.94, -56.0, False,
    ),
    (
        "通用吡啶类 N-烷基化制吡啶鎓溴盐 (R-Br / RDKit 推演)",
        "[n;X2;H0:1].[CX4;H3,H2:2]Br>>([n+:1][C:2].[Br-])",
        {}, {}, None, False, 283.15, 393.15, 0.068, 0.92, -52.0, False,
    ),
    (
        "通用吡啶类 N-烷基化制吡啶鎓氯盐 (R-Cl / RDKit 推演)",
        "[n;X2;H0:1].[CX4;H3,H2:2]Cl>>([n+:1][C:2].[Cl-])",
        {}, {}, None, False, 293.15, 403.15, 0.062, 0.90, -48.0, False,
    ),
    (
        "全通用 Wittig 烯化反应 (任意醛/酮 + 任意磷叶立德 / RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):2]=[O:3].[#6:4]=[P:5]([#6:6])([#6:7])[#6:8]>>[#6:1][C:2]=[#6:4].[O:3]=[P:5]([#6:6])([#6:7])[#6:8]",
        {}, {}, None, True, 188.15, 388.15, 0.070, 0.93, -142.0, False,
    ),
    (
        "通用环氧化物格氏试剂亲核开环增碳制高醇镁盐 (RDKit 推演)",
        "[#6:1][Mg][Br:9].[CX4:2]1[CX4:3][OX2:4]1>>[#6:1][C:2][C:3][O:4][Mg][Br:9]",
        {}, {}, None, True, 243.15, 343.15, 0.076, 0.93, -118.0, False,
    ),
    (
        "通用环氧化物亲核有机锂低温开环制高醇锂盐 (排除非亲核 t-BuLi / RDKit 推演)",
        "[#6;!$([CX4](C)(C)C):1][Li].[CX4:2]1[CX4:3][OX2:4]1>>([#6:1][C:2][C:3][O-:4].[Li+])",
        {}, {}, None, True, 188.15, 298.15, 0.078, 0.93, -126.0, False,
    ),
    (
        "通用环氧化物伯/仲胺亲核开环制 β-氨基醇 (RDKit 推演)",
        "[NX3;H2,H1;!$(NC=O):1].[CX4:2]1[CX4:3][OX2:4]1>>[N:1][C:2][C:3][OH1:4]",
        {}, {}, None, False, 293.15, 398.15, 0.064, 0.92, -88.0, False,
    ),
    (
        "通用 Dieckmann 分子内酯缩合制五元环 β-酮酸酯 (1,6-二酯 / RDKit 推演)",
        "[CX4:1]([C:2](=[O:3])[O:4][#6:5])[CX4:6][CX4:7][CX4;H2:9][C:10](=[O:11])[O:12][#6:13]>>[C:1]1[C:6][C:7][C:9]([C:10](=[O:11])[O:12][#6:13])[C:2]1(=[O:3]).[O:4][#6:5]",
        {}, {}, "base:strong", True, 323.15, 413.15, 0.056, 0.89, -38.0, False,
    ),
    (
        "通用 Dieckmann 分子内酯缩合制六元环 β-酮酸酯 (1,7-二酯 / RDKit 推演)",
        "[CX4:1]([C:2](=[O:3])[O:4][#6:5])[CX4:6][CX4:7][CX4:8][CX4;H2:9][C:10](=[O:11])[O:12][#6:13]>>[C:1]1[C:6][C:7][C:8][C:9]([C:10](=[O:11])[O:12][#6:13])[C:2]1(=[O:3]).[O:4][#6:5]",
        {}, {}, "base:strong", True, 323.15, 413.15, 0.054, 0.88, -36.0, False,
    ),
    (
        "通用 Claisen 酯缩合制 β-酮酸酯 (RDKit 推演)",
        "[#6;!$([C]([C]=O)[C]=O):1][C:2](=[O:3])[O:4][#6:5].[CX4;H2,H3;!$([C]([C]=O)[C]=O):6][C:7](=[O:8])[O:9][#6:10]>>[#6:1][C:2](=[O:3])[C:6][C:7](=[O:8])[O:9][#6:10].[O:4][#6:5]",
        {}, {}, "base:strong", True, 333.15, 413.15, 0.050, 0.86, -24.0, False,
        {"allow_self": True},
    ),
    (
        "通用丙二酸衍生物加热热脱羧制一元羧酸 (RDKit 推演)",
        "[CX4:1]([C:2](=[O:3])[OH1:4])[C:5](=O)[OH1]>>[C:1][C:2](=[O:3])[O:4]",
        {}, {"O=C=O": 1.0}, None, False, 398.15, 483.15, 0.062, 0.95, 18.0, True,
    ),
    (
        "通用 β-酮酸加热温和热脱羧制酮 (RDKit 推演)",
        "[CX4:1]([C:2](=[O:3])[#6:4])[C:5](=O)[OH1]>>[C:1][C:2](=[O:3])[#6:4]",
        {}, {"O=C=O": 1.0}, None, False, 323.15, 423.15, 0.080, 0.96, -28.0, True,
    ),
    (
        "通用苯腙酸催化 Fischer 吲哚 [3,3]-重排闭环制吲哚/咔唑 (RDKit 推演)",
        "[c:1]1([NH1:7][NX2:8]=[C:9]([#6:10])[CX4;H2,H1:11])[cH1:2][c:3][c:4][c:5][c:6]1>>[c:1]12[nH:7][c:9]([#6:10])[c:11][c:2]1[c:3][c:4][c:5][c:6]2",
        {}, {"N": 1.0}, "acid:general", False, 343.15, 433.15, 0.060, 0.90, -76.0, False,
    ),
    (
        "通用酮与仲胺酸催化脱水制 Stork 烯胺 (RDKit 推演)",
        "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):2](=O)[CX4;H2,H3:3].[NX3;H1;!$(NC=O):4]([#6:5])[#6:6]>>[#6:1][C:2]([N:4]([#6:5])[#6:6])=[C:3]",
        {}, {"O": 1.0}, "acid:general", False, 323.15, 413.15, 0.056, 0.89, -18.0, False,
    ),
    (
        "通用吡咯与二氯卡宾 Ciamician-Dennstedt 扩环重排制 3-氯吡啶 (RDKit 推演)",
        "[nH1:1]1[c:2][c:3][c:4][c:5]1>>[nH0:1]1[c:2][c:3][c:4]c(Cl)[c:5]1",
        {"Cl[C]Cl": 1.0, "[Na+].[OH-]": 1.0}, {"[Cl-].[Na+]": 1.0, "O": 1.0},
        None, False, 303.15, 383.15, 0.072, 0.87, -96.0, False,
    ),
    (
        "通用吡咯氯仿/NaOH Ciamician-Dennstedt 一锅扩环制 3-氯吡啶 (RDKit 推演)",
        "[nH1:1]1[c:2][c:3][c:4][c:5]1>>[nH0:1]1[c:2][c:3][c:4]c(Cl)[c:5]1",
        {"ClC(Cl)Cl": 1.0, "[Na+].[OH-]": 2.0}, {"[Cl-].[Na+]": 2.0, "O": 2.0},
        None, False, 313.15, 383.15, 0.062, 0.85, -110.0, False,
    ),
    (
        "通用芳基溴 NaNH2 苯炔 Diels-Alder 呋喃捕获制环氧二氢萘 (RDKit 推演)",
        "[c:1]([Br])[cH1:2].[cH1:3]1[cH1:4][cH1:5][cH1:6][o:7]1>>[c:1]1[C:3]2[C:4]=[C:5][C:6]([O:7]2)[c:2]1",
        {"[NH2-].[Na+]": 1.0}, {"[Br-].[Na+]": 1.0, "N": 1.0},
        None, True, 253.15, 363.15, 0.066, 0.89, -98.0, True,
    ),
    (
        "通用芳基氯 NaNH2 苯炔消除-加成胺化制芳胺 (RDKit 推演)",
        "[c:1](Cl)[cH1:2]>>[c:1](N)[cH1:2]",
        {"[NH2-].[Na+]": 1.0}, {"[Cl-].[Na+]": 1.0},
        None, True, 240.15, 363.15, 0.058, 0.87, -86.0, False,
    ),
    (
        "通用芳基溴 NaNH2 苯炔消除-加成胺化制芳胺 (RDKit 推演)",
        "[c:1](Br)[cH1:2]>>[c:1](N)[cH1:2]",
        {"[NH2-].[Na+]": 1.0}, {"[Br-].[Na+]": 1.0},
        None, True, 240.15, 363.15, 0.058, 0.87, -88.0, False,
    ),
    (
        "通用酰胺 LiAlH4 无水强还原制胺 (RCONR2 + LiAlH4 / RDKit 推演)",
        "[#6:1][C:2](=O)[NX3:3]>>[#6:1][CH2:2][N:3]",
        {"[AlH4-].[Li+]": 1.0}, {"[Li+].[O-][AlH2]": 1.0},
        None, True, 293.15, 363.15, 0.068, 0.91, -92.0, False,
    ),

    # ---- 20B. 碳负离子/烯醇负离子后续亲核取代与亲核加成 + 非亲核强碱/离子氢化物拔活泼氢（在下方由构建函数自动展开） ----

    # ---- 21. 有机锂与格氏试剂质子淬灭兜底（排在专项合成之后） ----
    (
        "通用有机锂醇类低温安全淬灭 (RLi + R'OH -> RH + R'OLi / RDKit 推演)",
        "[#6:1][Li].[#6:2][OH1:3]>>[#6:1].([#6:2][O-:3].[Li+])",
        {}, {}, None, False, 178.15, 380.15, 0.10, 0.99, -148.0, False,
    ),
    (
        "通用有机锂遇水质子淬灭 (RLi + H2O -> RH + LiOH / RDKit 推演)",
        "[#6:1][Li]>>[#6:1]",
        {"O": 1.0}, {"[Li+].[OH-]": 1.0}, None, False, 178.15, 380.15, 0.12, 0.99, -165.0, False,
    ),
    (
        "通用格氏试剂醇类安全淬灭 (RMgBr + R'OH -> RH + R'OMgBr / RDKit 推演)",
        "[#6:1][Mg][Br:9].[#6:2][OH1:3]>>[#6:1].[#6:2][O:3][Mg][Br:9]",
        {}, {}, None, False, 195.15, 380.15, 0.095, 0.98, -120.0, False,
    ),
    (
        "通用格氏试剂遇水质子淬灭 (RMgBr + H2O -> RH + Mg(OH)Br / RDKit 推演)",
        "[#6:1][Mg][Br]>>[#6:1]",
        {"O": 1.0}, {"[Br-].[Mg+2].[OH-]": 1.0}, None, False, 195.15, 420.15, 0.10, 0.98, -135.0, False,
    ),
]


def _build_carbanion_and_base_templates():
    """动态生成全套精确配平的碳负离子/烯醇负离子亲核取代、亲核加成、淬灭及非亲核强碱/离子氢化物拔氢模板"""
    extra = []
    metals = [
        ("Li", "[Li+]", "[Li+].[OH-]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]"),
        ("Na", "[Na+]", "[Na+].[OH-]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]"),
        ("K", "[K+]", "[K+].[OH-]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]"),
    ]
    carbanion_atom = "#6-;!$([C-]#[N+]);!$([C-]#N)"

    # 1) 碳负离子与烯醇负离子的亲核取代 (SN2 / 酰基化) 与亲核加成 (醛酮 / 环氧化物 / CO2 / Michael)
    for m_name, m_ion, m_oh, m_cl, m_br, m_i in metals:
        for hal, hal_salt, tmin, rate in (("I", m_i, 195.15, 0.078), ("Br", m_br, 203.15, 0.074), ("Cl", m_cl, 233.15, 0.066)):
            extra.append((
                f"通用碳负离子 SN2 亲核取代烷基化 ({m_name} 盐 + R-{hal} / RDKit 推演)",
                f"([{carbanion_atom}:1].{m_ion}).[CX4;H3,H2:2]{hal}>>[#6+0:1][C:2]",
                {}, {hal_salt: 1.0}, None, True, tmin, 373.15, rate, 0.93, -118.0, False,
                {"salt_ok": True},
            ))
            extra.append((
                f"通用烯醇负离子 α-SN2 亲核烷基化 ({m_name} 烯醇盐 + R-{hal} / RDKit 推演)",
                f"([CX3:1]=[CX3:2][O-:3].{m_ion}).[CX4;H3,H2:4]{hal}>>[C:1]([C:4])[C:2](=[O+0:3])",
                {}, {hal_salt: 1.0}, None, True, tmin, 353.15, rate, 0.92, -112.0, False,
                {"salt_ok": True},
            ))
        # 软碳负离子 (排除硬核 sp-炔基碳负离子) 对 α,β-不饱和羰基/腈优先发生 Michael 1,4-共轭加成 (HSAB 选择性)
        soft_carbanion = "#6-;!$([C-]#C);!$([C-]#[N+]);!$([C-]#N)"
        extra.append((
            f"通用软碳负离子 Michael 1,4-共轭加成 ({m_name} 盐 + α,β-不饱和羰基 / RDKit 推演)",
            f"([{soft_carbanion}:1].{m_ion}).[CH2,CH1:2]=[CH1,CH0:3][C:4](=[O:5])>>([#6+0:1][C:2][C:3]=[C:4][O-:5].{m_ion})",
            {}, {}, None, True, 203.15, 353.15, 0.072, 0.92, -86.0, False,
            {"salt_ok": True, "priority": 295},
        ))
        extra.append((
            f"通用软碳负离子 Michael 1,4-共轭加成 ({m_name} 盐 + 丙烯腈 / RDKit 推演)",
            f"([{soft_carbanion}:1].{m_ion}).[CH2,CH1:2]=[CH1,CH0:3][C:4]#[N:5]>>([#6+0:1][C:2][C-:3][C:4]#[N:5].{m_ion})",
            {}, {}, None, True, 203.15, 353.15, 0.072, 0.92, -88.0, False,
            {"salt_ok": True, "priority": 295},
        ))
        # 亲核加成醛 / 酮 -> 醇盐（双稳定软碳负离子排除共轭烯酮 1,2-加成，遵循 HSAB 优先 1,4-Michael）
        hard_carbanion_12 = f"{carbanion_atom};!$([C-](C=O)C=O);!$([C-](C=O)C#N);!$([C-](C#N)C#N)"
        extra.append((
            f"通用碳负离子对醛/酮亲核加成制醇盐 ({m_name} 盐 / RDKit 推演)",
            f"([{hard_carbanion_12}:1].{m_ion}).[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):2]=[O:3]>>([#6+0:1][C:2][O-:3].{m_ion})",
            {}, {}, None, True, 188.15, 343.15, 0.076, 0.92, -104.0, False,
            {"salt_ok": True},
        ))
        extra.append((
            f"通用烯醇负离子定向羟醛亲核加成 ({m_name} 烯醇盐 + 醛/酮 / RDKit 推演)",
            f"([CX3:1]=[CX3:2][O-:3].{m_ion}).[C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):4]=[O:5]>>([C:1]([C:4][O-:5])[C:2](=[O+0:3]).{m_ion})",
            {}, {}, None, True, 188.15, 313.15, 0.074, 0.91, -96.0, False,
            {"salt_ok": True},
        ))
        # 环氧化物亲核开环（攻击位阻较小端）
        extra.append((
            f"通用碳负离子对环氧化物亲核开环加成 ({m_name} 盐 / RDKit 推演)",
            f"([{carbanion_atom}:1].{m_ion}).[CX4:2]1[CX4:3][OX2:4]1>>([#6+0:1][C:2][C:3][O-:4].{m_ion})",
            {}, {}, None, True, 188.15, 343.15, 0.074, 0.92, -128.0, False,
            {"salt_ok": True, "regio": ("less_substituted", 2)},
        ))
        # 烯醇负离子对酰氯亲核 C-酰基化制 1,3-二酮
        extra.append((
            f"通用烯醇负离子对酰氯亲核 C-酰基化制 1,3-二酮 ({m_name} 烯醇盐 / RDKit 推演)",
            f"([CX3:1]=[CX3:2][O-:3].{m_ion}).[C:4](=[O:5])Cl>>[C:1]([C:4](=[O:5]))[C:2](=[O+0:3])",
            {}, {m_cl: 1.0}, None, True, 188.15, 323.15, 0.076, 0.91, -118.0, False,
            {"salt_ok": True},
        ))
        # Ziegler-Hafner 薁合成 Step 1：N-烷基吡啶鎓盐 (I-/Br-/Cl-) + 环戊二烯负离子盐 -> 富烯多烯胺中间体
        for hal, hal_salt in (("I", m_i), ("Br", m_br), ("Cl", m_cl)):
            extra.append((
                f"Ziegler-Hafner 薁合成 Step 1：N-烷基吡啶鎓 ({hal}-) + 环戊二烯{m_name}亲核开环制富烯多烯胺 (RDKit 推演)",
                f"([n+:1]([#6:7])1[cH1:2][c:3][c:4][c:5][cH1:6]1.[{hal}-]).([cH1-:8]2[cH1:9][cH1:10][cH1:11][cH1:12]2.{m_ion})>>[#6:7][NH1+0:1][CH1:6]=[C:5][C:4]=[C:3][CH1:2]=[C+0:8]2[CH1:9]=[CH1:10][CH1:11]=[CH1:12]2",
                {}, {hal_salt: 1.0}, None, True, 263.15, 533.15, 0.080, 0.92, -62.0, False,
                {"salt_ok": True},
            ))
        # 环氧化物醇盐开环制烷氧基醇盐 (排除大位阻叔丁醇盐，进攻位阻较小端)
        extra.append((
            f"通用环氧化物醇盐亲核开环制烷氧基醇盐 ({m_name} 醇盐 / RDKit 推演)",
            f"([#6;!$(C=O);!$([CX4](C)(C)C):1][O-:2].{m_ion}).[CX4:3]1[CX4:4][OX2:5]1>>([#6:1][O+0:2][C:3][C:4][O-:5].{m_ion})",
            {}, {}, None, True, 273.15, 373.15, 0.068, 0.92, -96.0, False,
            {"salt_ok": True, "regio": ("less_substituted", 3)},
        ))
        # 羧酸 + 醇盐 优先酸碱中和成羧酸盐 + 醇 (pKa 4.5 vs 16，绝不直接酯化)
        extra.append((
            f"通用羧酸与醇盐酸碱中和制羧酸盐 ({m_name} 醇盐 / RDKit 推演)",
            f"[C:1](=[O:2])[OH1].([#6;!$(C=O):3][O-:4].{m_ion})>>([C:1](=[O:2])[O-].{m_ion}).[#6:3][O+0H1:4]",
            {}, {}, None, False, 253.15, 383.15, 0.14, 0.98, -58.0, False,
            {"salt_ok": True},
        ))
        # 酰氯亲核酰基取代 (C-酰基化)
        extra.append((
            f"通用碳负离子对酰氯亲核 C-酰基化 ({m_name} 盐 / RDKit 推演)",
            f"([{carbanion_atom}:1].{m_ion}).[C:2](=[O:3])Cl>>[#6+0:1][C:2](=[O:3])",
            {}, {m_cl: 1.0}, None, True, 195.15, 343.15, 0.076, 0.92, -122.0, False,
            {"salt_ok": True},
        ))
        # 干冰 CO2 亲核羧化
        extra.append((
            f"通用碳负离子 CO2 亲核加成羧化 ({m_name} 盐 / RDKit 推演)",
            f"([{carbanion_atom}:1].{m_ion})>>([#6+0:1]C(=O)[O-].{m_ion})",
            {"O=C=O": 1.0}, {}, None, True, 188.15, 323.15, 0.074, 0.93, -110.0, False,
            {"salt_ok": True},
        ))

    # 2) 按真实有机化学 pKa 梯度分级：不同酸性的活泼氢严格匹配对应强度的碱
    # Tier 2 (pKa ~9-13: 丙二酸酯/β-二羰基/丙二腈/硝基烷烃) -> NaOH/KOH/NaOMe/NaOEt 即可拔氢
    # Tier 3 (pKa ~16: 环戊二烯) -> 醇盐/强碱/NaOH/KOH/活泼金属均可拔氢
    # Tier 4 (pKa ~19-25: 酮/酯/腈 α-H) -> 需 LDA/HMDS盐/t-BuLi/NaH/KH/NaNH2 (KOtBu 仅限酮，排除 NaOH/NaOEt 定量成盐)
    # Tier 5 (pKa ~23-25: 端炔) -> 需 NaNH2/LDA/HMDS盐/t-BuLi/n-BuLi/NaH/KH/活泼金属 (排除 NaOH/NaOEt/KOtBu)
    # Tier 6 (pKa ~31: 普通缩硫醛) -> 仅限丁基锂 (n-BuLi/s-BuLi/t-BuLi)
    # (label, reagent_smiles, conj_acid_smiles, m_ion, m_cl, m_br, m_i, gas, ws, tmin, tmax, do_ketone, do_ester_nitrile, do_alkyne)
    deprot_bases = [
        ("LDA", "CC(C)[N-]C(C)C.[Li+]", "CC(C)NC(C)C", "[Li+]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]", False, True, 178.15, 303.15, True, True, True),
        ("LiHMDS", "C[Si](C)(C)[N-][Si](C)(C)C.[Li+]", "C[Si](C)(C)N[Si](C)(C)C", "[Li+]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]", False, True, 178.15, 313.15, True, True, True),
        ("NaHMDS", "C[Si](C)(C)[N-][Si](C)(C)C.[Na+]", "C[Si](C)(C)N[Si](C)(C)C", "[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", False, True, 178.15, 313.15, True, True, True),
        ("KHMDS", "C[Si](C)(C)[N-][Si](C)(C)C.[K+]", "C[Si](C)(C)N[Si](C)(C)C", "[K+]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]", False, True, 178.15, 313.15, True, True, True),
        ("t-BuLi", "[Li][C](C)(C)C", "CC(C)C", "[Li+]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]", True, True, 178.15, 278.15, True, True, True),
        ("NaH", "[Na+].[H-]", "[H][H]", "[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", True, True, 253.15, 373.15, True, True, True),
        ("KH", "[H-].[K+]", "[H][H]", "[K+]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]", True, True, 243.15, 373.15, True, True, True),
        ("LiH", "[H-].[Li+]", "[H][H]", "[Li+]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]", True, True, 273.15, 393.15, False, False, False),
        ("NaNH2", "[NH2-].[Na+]", "N", "[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", True, True, 223.15, 363.15, True, True, True),
        ("KOtBu", "CC(C)(C)[O-].[K+]", "CC(C)(C)O", "[K+]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]", False, True, 263.15, 383.15, True, False, False),
        ("NaOEt", "CC[O-].[Na+]", "CCO", "[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", False, True, 263.15, 373.15, False, False, False),
        ("NaOMe", "C[O-].[Na+]", "CO", "[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", False, True, 263.15, 373.15, False, False, False),
        ("NaOH", "[Na+].[OH-]", "O", "[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", False, False, 268.15, 323.15, False, False, False),
        ("KOH", "[K+].[OH-]", "O", "[K+]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]", False, False, 268.15, 323.15, False, False, False),
    ]
    for b_name, b_sm, b_acid, m_ion, m_cl, m_br, m_i, b_gas, b_ws, tmin, tmax, do_ketone, do_ester_nitrile, do_alkyne in deprot_bases:
        # A. 活性亚甲基 (β-二羰基 / 丙二酸酯 / 乙酰乙酸酯 / β-酮腈 / 丙二腈, pKa 9~13：NaOH/NaOEt 即可拔氢！)
        for ch_in, ch_out in (("CH2", "CH1-"), ("CH1", "CH0-")):
            extra.append((
                f"通用活性亚甲基 {b_name} 去质子化制碳负离子盐 (β-二羰基 / RDKit 推演)",
                f"[{ch_in}:1]([C:2](=[O:3]))[C:4](=[O:5])>>([{ch_out}:1]([C:2](=[O:3]))[C:4](=[O:5]).{m_ion})",
                {b_sm: 1.0}, {b_acid: 1.0}, None, b_ws, tmin, tmax, 0.088, 0.96, -82.0 if b_ws else -36.0, b_gas,
            ))
            extra.append((
                f"通用活性亚甲基 {b_name} 去质子化制碳负离子盐 (氰乙酸酯/β-酮腈 / RDKit 推演)",
                f"[{ch_in}:1]([C:2]#[N:3])[C:4](=[O:5])>>([{ch_out}:1]([C:2]#[N:3])[C:4](=[O:5]).{m_ion})",
                {b_sm: 1.0}, {b_acid: 1.0}, None, b_ws, tmin, tmax, 0.088, 0.96, -84.0 if b_ws else -38.0, b_gas,
            ))
            extra.append((
                f"通用丙二腈类 {b_name} 去质子化制碳负离子盐 (RDKit 推演)",
                f"[{ch_in}:1]([C:2]#[N:3])[C:4]#[N:5]>>([{ch_out}:1]([C:2]#[N:3])[C:4]#[N:5].{m_ion})",
                {b_sm: 1.0}, {b_acid: 1.0}, None, b_ws, tmin, tmax, 0.088, 0.96, -86.0 if b_ws else -40.0, b_gas,
            ))
        # B. 硝基烷烃 α-H 拔氢 (pKa ~10：NaOH/NaOEt 即可拔氢)
        for ch_in, ch_out in (("CH3", "CH2-"), ("CH2", "CH1-"), ("CH1", "CH0-")):
            extra.append((
                f"通用硝基烷烃 {b_name} 去质子化制硝基碳负离子盐 (RDKit 推演)",
                f"[{ch_in}:1][N+:2](=[O:3])[O-:4]>>([{ch_out}:1][N+:2](=[O:3])[O-:4].{m_ion})",
                {b_sm: 1.0}, {b_acid: 1.0}, None, b_ws, tmin, tmax, 0.086, 0.95, -78.0 if b_ws else -34.0, b_gas,
            ))
        # C. 环戊二烯拔氢 (pKa ~16：无水条件与醇钠/NaOH/KOH/强碱形成 6π 芳香负离子盐，遇水则反向水解)
        extra.append((
            f"通用环戊二烯 {b_name} 去质子化制环戊二烯负离子盐 (RDKit 推演)",
            f"[CH2;R:1]1[CH1;R:2]=[CH1;R:3][CH1;R:4]=[CH1;R:5]1>>([cH1-:1]1[cH1:2][cH1:3][cH1:4][cH1:5]1.{m_ion})",
            {b_sm: 1.0}, {b_acid: 1.0}, None, True, tmin, tmax, 0.086, 0.96, -88.0 if b_ws else -32.0, b_gas,
        ))
        # D. 端炔 sp-CH 拔氢 (pKa ~25：仅超强碱，排除 NaOH/NaOEt/KOtBu)
        if do_alkyne:
            extra.append((
                f"通用端炔 {b_name} 去质子化制炔基碳负离子盐 (RDKit 推演)",
                f"[#6:1][C:2]#[CH1:3]>>([#6:1][C:2]#[CH0-:3].{m_ion})",
                {b_sm: 1.0}, {b_acid: 1.0}, None, True, tmin, tmax, 0.084, 0.95, -92.0, b_gas,
            ))
        # E. 酮 α-H (pKa ~19-20) 与酯/腈 α-H (pKa ~24-25) 按酸性分级拔氢（大位阻碱动力学唯一优先：CH3 > CH2 > CH）
        if do_ketone:
            carb_filter = "!$(C(=O)[OH1]);!$(C(=O)[O-]);!$(C(=O)Cl);!$(C(=O)N)" if do_ester_nitrile else "!$(C(=O)[OH1]);!$(C(=O)[O-]);!$(C(=O)Cl);!$(C(=O)N);!$(C(=O)O[#6])"
            is_kinetic_base = b_name in ("LDA", "LiHMDS", "NaHMDS", "KHMDS", "t-BuLi")
            for ch_in, ch_out in (("CH3", "CH2"), ("CX4;H2", "CH1"), ("CX4;H1", "C")):
                extra_guard = ""
                if is_kinetic_base:
                    if ch_in == "CX4;H2":
                        extra_guard = ";!$(C(=O)[CH3])"
                    elif ch_in == "CX4;H1":
                        extra_guard = ";!$(C(=O)[CH3]);!$(C(=O)[CX4;H2])"
                extra.append((
                    f"通用酮/酯 {b_name} 动力学去质子化制烯醇负离子盐 (非亲核强碱 / RDKit 推演)",
                    f"[{ch_in}:1][C;{carb_filter}{extra_guard}:2](=[O:3])>>([{ch_out}:1]=[C:2]([O-:3]).{m_ion})",
                    {b_sm: 1.0}, {b_acid: 1.0}, None, True, tmin, tmax, 0.080, 0.94, -76.0, b_gas,
                ))
        if do_ester_nitrile:
            for ch_in, ch_out in (("CH3", "CH2-"), ("CX4;H2", "CH1-"), ("CX4;H1", "CH0-")):
                extra.append((
                    f"通用有机腈 {b_name} 去质子化制 α-氰基碳负离子盐 (RDKit 推演)",
                    f"[{ch_in};!$(C(C#N)C#N);!$(C(C#N)C=O):1][C:2]#[N:3]>>([{ch_out}:1][C:2]#[N:3].{m_ion})",
                    {b_sm: 1.0}, {b_acid: 1.0}, None, True, tmin, tmax, 0.078, 0.93, -74.0, b_gas,
                ))
        # F. 醇羟基/酚羟基遇离子型氢化物与大位阻非亲核碱 -> 仅酸碱拔氢制醇盐/酚盐 (绝不亲核还原!)
        if b_name in ("NaH", "KH", "LiH", "LDA", "LiHMDS", "NaHMDS", "KHMDS"):
            extra.append((
                f"通用醇/酚 {b_name} 非亲核去质子化制醇盐/酚盐 (RDKit 推演)",
                f"[#6;!$(C=O):1][OH1:2]>>([#6:1][O-:2].{m_ion})",
                {b_sm: 1.0}, {b_acid: 1.0}, None, True, tmin, tmax, 0.095, 0.98, -96.0, b_gas,
            ))
        # G. 大位阻非亲核强碱 (t-BuLi / LDA / LiHMDS / NaHMDS / KHMDS) 与离子氢化物 (NaH / KH) 对卤代烷只发生 E2 消除 (不走 SN2 也不还原!)
        if b_name in ("t-BuLi", "LDA", "LiHMDS", "NaHMDS", "KHMDS", "NaH", "KH"):
            e2_regio = ("zaitsev_e2", 1) if b_name in ("NaH", "KH") else ("hofmann_e2", 1)
            for hal, hal_salt in (("I", m_i), ("Br", m_br), ("Cl", m_cl)):
                extra.append((
                    f"通用卤代烷 {b_name} 非亲核强碱 E2 消除制烯烃 (R-{hal} / RDKit 推演)",
                    f"[CX4;H1,H2,H3:1][CX4;!r3:2]{hal}>>[C:1]=[C:2]",
                    {b_sm: 1.0}, {b_acid: 1.0, hal_salt: 1.0}, None, True, max(tmin, 243.15), tmax + 30.0, 0.062, 0.90, -78.0, b_gas,
                    {"regio": e2_regio},
                ))

    # 2b) 活泼碱金属 (Na / K / Li) 与含活泼氢物种直接反应放 H2↑ 制金属盐 / 碳负离子盐 (2 RH + 2 M -> 2 R-M+ + H2↑)
    active_metals = [
        ("金属钠 (Na)", "[Na]", "[Na+]", 253.15, 383.15, True),
        ("金属钾 (K)", "[K]", "[K+]", 243.15, 378.15, True),
        ("金属锂 (Li)", "[Li]", "[Li+]", 263.15, 393.15, False),
    ]
    for am_name, am_sm, m_ion, tmin, tmax, do_alkyne_metal in active_metals:
        # 环戊二烯 + 活泼金属 -> 环戊二烯基钠/钾/锂 + H2↑ (覆盖 -20°C ~ 85°C，如 -0.5°C 即可反应!)
        extra.append((
            f"通用环戊二烯与{am_name}反应制环戊二烯负离子盐 (放 H2↑ / RDKit 推演)",
            f"[CH2;R:1]1[CH1;R:2]=[CH1;R:3][CH1;R:4]=[CH1;R:5]1>>([cH1-:1]1[cH1:2][cH1:3][cH1:4][cH1:5]1.{m_ion})",
            {am_sm: 2.0}, {"[H][H]": 1.0}, None, True, tmin, tmax, 0.088, 0.96, -165.0, True,
            {"sub_coeff": 2.0},
        ))
        # 活性亚甲基 (丙二酸酯/β-二羰基/β-酮腈/丙二腈) + 活泼金属 -> 碳负离子盐 + H2↑
        for ch_in, ch_out in (("CH2", "CH1-"), ("CH1", "CH0-")):
            extra.append((
                f"通用活性亚甲基与{am_name}反应制碳负离子盐 (β-二羰基 / 放 H2↑ / RDKit 推演)",
                f"[{ch_in}:1]([C:2](=[O:3]))[C:4](=[O:5])>>([{ch_out}:1]([C:2](=[O:3]))[C:4](=[O:5]).{m_ion})",
                {am_sm: 2.0}, {"[H][H]": 1.0}, None, True, tmin + 10.0, tmax, 0.082, 0.95, -160.0, True,
                {"sub_coeff": 2.0},
            ))
            extra.append((
                f"通用活性亚甲基与{am_name}反应制碳负离子盐 (氰乙酸酯/β-酮腈 / 放 H2↑ / RDKit 推演)",
                f"[{ch_in}:1]([C:2]#[N:3])[C:4](=[O:5])>>([{ch_out}:1]([C:2]#[N:3])[C:4](=[O:5]).{m_ion})",
                {am_sm: 2.0}, {"[H][H]": 1.0}, None, True, tmin + 10.0, tmax, 0.082, 0.95, -162.0, True,
                {"sub_coeff": 2.0},
            ))
        # 硝基烷烃 + 活泼金属 -> 硝基碳负离子盐 + H2↑
        for ch_in, ch_out in (("CH3", "CH2-"), ("CH2", "CH1-")):
            extra.append((
                f"通用硝基烷烃与{am_name}反应制硝基碳负离子盐 (放 H2↑ / RDKit 推演)",
                f"[{ch_in}:1][N+:2](=[O:3])[O-:4]>>([{ch_out}:1][N+:2](=[O:3])[O-:4].{m_ion})",
                {am_sm: 2.0}, {"[H][H]": 1.0}, None, True, tmin + 10.0, tmax, 0.080, 0.94, -155.0, True,
                {"sub_coeff": 2.0},
            ))
        # 端炔 + 金属钠/钾 -> 炔基钠/钾 + H2↑
        if do_alkyne_metal:
            extra.append((
                f"通用端炔与{am_name}反应制炔基碳负离子盐 (放 H2↑ / RDKit 推演)",
                f"[#6:1][C:2]#[CH1:3]>>([#6:1][C:2]#[CH0-:3].{m_ion})",
                {am_sm: 2.0}, {"[H][H]": 1.0}, None, True, tmin + 20.0, tmax + 20.0, 0.076, 0.94, -148.0, True,
                {"sub_coeff": 2.0},
            ))
        # 任意醇/酚/羧酸 + 活泼金属 -> 醇盐/酚盐/羧酸盐 + H2↑
        extra.append((
            f"通用醇/酚与{am_name}反应制醇盐/酚盐 (放 H2↑ / RDKit 推演)",
            f"[#6;!$(C=O):1][OH1:2]>>([#6:1][O-:2].{m_ion})",
            {am_sm: 2.0}, {"[H][H]": 1.0}, None, True, tmin, tmax, 0.095, 0.97, -185.0, True,
            {"sub_coeff": 2.0},
        ))
        extra.append((
            f"通用羧酸与{am_name}反应制羧酸盐 (放 H2↑ / RDKit 推演)",
            f"[#6:1][C:2](=[O:3])[OH1:4]>>([#6:1][C:2](=[O:3])[O-:4].{m_ion})",
            {am_sm: 2.0}, {"[H][H]": 1.0}, None, False, tmin, tmax, 0.11, 0.98, -220.0, True,
            {"sub_coeff": 2.0},
        ))

    # 3) 碳负离子与烯醇负离子的质子化淬灭：
    #    - 强碱性碳负离子 (pKa >= 16: 炔基/单氰基/环戊二烯/酮酯烯醇盐) 遇水立即淬灭；
    #    - 弱碱性稳定碳负离子 (pKa 9~13: β-二羰基/β-酮腈/丙二腈/硝基碳负离子) 在水中稳定，需用酸 (HCl) 酸化淬灭！
    water_quench_guard = "!$([C-](C=O)C=O);!$([C-](C=O)C#N);!$([C-](C#N)C#N);!$([C-][N+](=O)[O-])"
    for m_name, m_ion, m_oh, m_cl, _m_br, _m_i in metals:
        for ch_in, ch_out in (("CH2-", "CH3+0"), ("CH1-", "CH2+0"), ("CH0-;!$([C-]#[N+]);!$([C-]#N)", "CH1+0"), ("cH1-", "CH2+0")):
            extra.append((
                f"通用强碱性碳负离子遇水质子化淬灭 ({m_name} 盐 / pKa>=16 / RDKit 推演)",
                f"([{ch_in};{water_quench_guard}:1].{m_ion})>>[{ch_out}:1]",
                {"O": 1.0}, {m_oh: 1.0}, None, False, 188.15, 383.15, 0.12, 0.99, -110.0, False,
                {"salt_ok": True},
            ))
            extra.append((
                f"通用碳负离子盐酸酸化淬灭 ({m_name} 盐 / RDKit 推演)",
                f"([{ch_in}:1].{m_ion})>>[{ch_out}:1]",
                {"Cl": 1.0}, {m_cl: 1.0}, None, False, 188.15, 383.15, 0.14, 0.99, -135.0, False,
                {"salt_ok": True},
            ))
        for ch_in, ch_out in (("CH2", "CH3"), ("CH1", "CH2"), ("CX3;H0", "CH1")):
            extra.append((
                f"通用烯醇负离子遇水质子化淬灭 ({m_name} 烯醇盐 / RDKit 推演)",
                f"([{ch_in}:1]=[CX3:2][O-:3].{m_ion})>>[{ch_out}:1][C:2](=[O+0:3])",
                {"O": 1.0}, {m_oh: 1.0}, None, False, 188.15, 383.15, 0.12, 0.99, -95.0, False,
                {"salt_ok": True},
            ))
            extra.append((
                f"通用烯醇负离子盐酸酸化淬灭 ({m_name} 烯醇盐 / RDKit 推演)",
                f"([{ch_in}:1]=[CX3:2][O-:3].{m_ion})>>[{ch_out}:1][C:2](=[O+0:3])",
                {"Cl": 1.0}, {m_cl: 1.0}, None, False, 188.15, 383.15, 0.14, 0.99, -120.0, False,
                {"salt_ok": True},
            ))
    return extra


def _build_long_chain_templates():
    """长线合成网络核心桥接模板：
    1) 盐态游离化 & 酸化/碱化全闭环（胺盐/羧酸盐/醇盐/酚盐/格氏镁盐）
    2) 通用磺酰氯 -> 磺酸酯 (OTs/OMs) 活化离去基及 SN2/E2 闭环 + 磺酰胺合成
    3) 保护基全套闭环（TMS/THP/Bn/Boc 仲胺/t-Bu 酯/Ac 醇酚保护与脱保护）
    4) 分子内关环模板族（内酯、内酰胺、环醚、环胺、Robinson 分子内羟醛、分子内 FC 酰基化、香豆素、苯并杂环）
    5) 长线高频断链转化（酚一锅醚化、芳胺选择性 N-酰化、还原胺化、Clemmensen/Wolff-Kishner 脱氧、腈加氢/水解、酯胺解）
    """
    extra = []
    metals = [
        ("Na", "[Na+]", "[Na+].[OH-]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]"),
        ("K", "[K+]", "[K+].[OH-]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]"),
        ("Li", "[Li+]", "[Li+].[OH-]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]"),
    ]

    # ---- A. 全盐态游离化与酸化/碱化闭环 ----
    for m_name, m_ion, m_oh, m_cl, m_br, m_i in metals:
        # 1) 羧酸盐 HBr / H2SO4 酸化游离（补齐原仅有 HCl 的断链）+ 二元羧酸二金属盐分步酸化游离
        extra.append((
            f"通用羧酸{m_name}盐氢溴酸酸化游离 (RDKit 推演)",
            f"([#6:1][C:2](=[O:3])[O-:4].{m_ion})>>[#6:1][C:2](=[O:3])[OH1+0:4]",
            {"Br": 1.0}, {m_br: 1.0}, None, False, 263.15, 383.15, 0.14, 0.99, -46.0, False,
            {"salt_ok": True, "priority": 140},
        ))
        extra.append((
            f"通用二元羧酸二{m_name}盐盐酸分步酸化游离 (RDKit 推演)",
            f"([#6:1][C:2](=[O:3])[O-:4].{m_ion}.{m_ion})>>([#6:1][C:2](=[O:3])[OH1+0:4].{m_ion})",
            {"Cl": 1.0}, {m_cl: 1.0}, None, False, 263.15, 383.15, 0.14, 0.99, -46.0, False,
            {"salt_ok": True, "priority": 142},
        ))
        extra.append((
            f"通用二元羧酸二{m_name}盐氢溴酸分步酸化游离 (RDKit 推演)",
            f"([#6:1][C:2](=[O:3])[O-:4].{m_ion}.{m_ion})>>([#6:1][C:2](=[O:3])[OH1+0:4].{m_ion})",
            {"Br": 1.0}, {m_br: 1.0}, None, False, 263.15, 383.15, 0.14, 0.99, -46.0, False,
            {"salt_ok": True, "priority": 142},
        ))
        # 2) 醇盐 / 酚盐遇水或酸游离回醇/酚（补齐脱质子后回游离态）
        extra.append((
            f"通用醇{m_name}盐遇水温和游离成醇 (RDKit 推演)",
            f"([CX4:1][O-:2].{m_ion})>>[C:1][OH1+0:2]",
            {"O": 1.0}, {m_oh: 1.0}, None, False, 243.15, 383.15, 0.13, 0.98, -58.0, False,
            {"salt_ok": True, "priority": 160},
        ))
        extra.append((
            f"通用酚{m_name}盐盐酸酸化游离成酚 (RDKit 推演)",
            f"([c:1][O-:2].{m_ion})>>[c:1][OH1+0:2]",
            {"Cl": 1.0}, {m_cl: 1.0}, None, False, 263.15, 383.15, 0.14, 0.99, -54.0, False,
            {"salt_ok": True, "priority": 165},
        ))
        extra.append((
            f"通用酚{m_name}盐氢溴酸酸化游离成酚 (RDKit 推演)",
            f"([c:1][O-:2].{m_ion})>>[c:1][OH1+0:2]",
            {"Br": 1.0}, {m_br: 1.0}, None, False, 263.15, 383.15, 0.14, 0.99, -54.0, False,
            {"salt_ok": True, "priority": 165},
        ))
        # 3) 胺盐酸盐 / 氢溴酸盐 / 氢碘酸盐碱化游离成游离胺（伯/仲/叔胺 + 吡啶质子盐）
        for x_name, x_ion, mx_salt in (("Cl", "[Cl-]", m_cl), ("Br", "[Br-]", m_br), ("I", "[I-]", m_i)):
            for nh_tag, nh_in, nh_out in (
                ("伯胺", "NH3+", "NH2+0"),
                ("仲胺", "NH2+;X4", "NH1+0"),
                ("叔胺", "NH1+;X4", "NH0+0"),
                ("杂芳胺", "nH1+", "nH0+0"),
            ):
                extra.append((
                    f"通用{nh_tag}{x_name}盐 {m_name}OH 碱化游离成游离胺 (RDKit 推演)",
                    f"([{nh_in}:1].{x_ion})>>[{nh_out}:1]",
                    {m_oh: 1.0}, {mx_salt: 1.0, "O": 1.0}, None, False, 263.15, 373.15, 0.14, 0.99, -52.0, False,
                    {"salt_ok": True, "priority": 170},
                ))
        # 4) 酚一锅 Williamson 醚化（Ar-OH + R-X + MOH -> Ar-OR + MX + H2O）
        for x_sym, mx_salt in (("Br", m_br), ("Cl", m_cl), ("I", m_i)):
            extra.append((
                f"通用酚一锅 Williamson 醚化 ({m_name}OH / R-{x_sym} / RDKit 推演)",
                f"[c:1][OH1:2].[CX4;H3,H2,H1:3]{x_sym}>>[c:1][O:2][C:3]",
                {m_oh: 1.0}, {mx_salt: 1.0, "O": 1.0}, None, False, 303.15, 413.15, 0.064, 0.91, -68.0, False,
                {"priority": 125},
            ))
            extra.append((
                f"通用脂肪醇一锅 Williamson 醚化 ({m_name}OH / R-{x_sym} / RDKit 推演)",
                f"[CX4:1][OH1:2].[CX4;H3,H2:3]{x_sym}>>[C:1][O:2][C:3]",
                {m_oh: 1.0}, {mx_salt: 1.0, "O": 1.0}, None, False, 313.15, 413.15, 0.056, 0.87, -56.0, False,
                {"priority": 115},
            ))
            # 5) 酚羟基一锅 K2CO3/Na2CO3 温和碱醚化（2 ArOH + 2 RX + M2CO3 -> 2 ArOR + 2 MX + CO2 + H2O）
            if m_name in ("Na", "K"):
                m2co3 = "O=C([O-])[O-].[K+].[K+]" if m_name == "K" else "O=C([O-])[O-].[Na+].[Na+]"
                extra.append((
                    f"通用酚碳酸{m_name}温和一锅 Williamson 醚化 (R-{x_sym} / RDKit 推演)",
                    f"[c:1][OH1:2].[CX4;H3,H2,H1:3]{x_sym}>>[c:1][O:2][C:3]",
                    {m2co3: 0.5}, {mx_salt: 1.0, "O": 0.5, "O=C=O": 0.5}, None, False, 323.15, 423.15, 0.060, 0.92, -52.0, True,
                    {"priority": 128},
                ))

    # 6) 格氏烷氧基卤化镁 / 羧酸卤化镁按卤素精确配平水解与酸化游离
    for x_sym, mg_oh_x, mg_cl_x in (
        ("Br", "[Br-].[Mg+2].[OH-]", "[Br-].[Cl-].[Mg+2]"),
        ("Cl", "[Cl-].[Mg+2].[OH-]", "[Mg+2].[Cl-].[Cl-]"),
        ("I", "[I-].[Mg+2].[OH-]", "[Cl-].[I-].[Mg+2]"),
    ):
        extra.append((
            f"通用格氏烷氧基{x_sym}化镁纯水水解成醇 (RDKit 推演)",
            f"[#6;!$(C=O):1][O:2][Mg]{x_sym}>>[#6:1][OH1:2]",
            {"O": 1.0}, {mg_oh_x: 1.0}, None, False, 253.15, 363.15, 0.14, 0.97, -64.0, False,
            {"priority": 172},
        ))
        extra.append((
            f"通用格氏烷氧基{x_sym}化镁盐酸酸化水解成醇 (RDKit 推演)",
            f"[#6;!$(C=O):1][O:2][Mg]{x_sym}>>[#6:1][OH1:2]",
            {"Cl": 1.0}, {mg_cl_x: 1.0}, None, False, 253.15, 363.15, 0.15, 0.98, -75.0, False,
            {"priority": 176},
        ))
        extra.append((
            f"通用格氏羧酸{x_sym}化镁盐酸酸化游离成羧酸 (RDKit 推演)",
            f"[#6:1][C:2](=[O:3])[O:4][Mg]{x_sym}>>[#6:1][C:2](=[O:3])[OH1:4]",
            {"Cl": 1.0}, {mg_cl_x: 1.0}, None, False, 253.15, 363.15, 0.15, 0.98, -68.0, False,
            {"priority": 176},
        ))

    # 胺盐酸盐用碳酸氢钠温和游离
    for x_name, x_ion, nax in (("Cl", "[Cl-]", "[Cl-].[Na+]"), ("Br", "[Br-]", "[Br-].[Na+]")):
        for nh_tag, nh_in, nh_out in (("伯胺", "NH3+", "NH2+0"), ("仲胺", "NH2+;X4", "NH1+0"), ("叔胺", "NH1+;X4", "NH0+0")):
            extra.append((
                f"通用{nh_tag}{x_name}盐碳酸氢钠温和游离成游离胺 (RDKit 推演)",
                f"([{nh_in}:1].{x_ion})>>[{nh_out}:1]",
                {"O=C([O-])O.[Na+]": 1.0}, {nax: 1.0, "O": 1.0, "O=C=O": 1.0}, None, False, 273.15, 363.15, 0.12, 0.98, -32.0, True,
                {"salt_ok": True, "priority": 168},
            ))

    # ---- B. 通用磺酰氯 -> 磺酸酯 (OTs/OMs) 离去基与磺酰胺 ----
    extra.extend([
        (
            "通用醇磺酰氯化制磺酸酯活化石 (OTs/OMs 离去基 / RDKit 推演)",
            "[CX4:1][OH1:2].[#6:3][S:4](=[O:5])(=[O:6])Cl>>[C:1][O:2][S:4](=[O:5])(=[O:6])[#6:3]",
            {}, {"Cl": 1.0}, "base:mild", True, 268.15, 343.15, 0.082, 0.94, -58.0, True,
            {"priority": 240},
        ),
        (
            "通用磺酰氯与伯/仲胺缩合制磺酰胺 (磺胺核心步 / RDKit 推演)",
            "[#6:1][S:2](=[O:3])(=[O:4])Cl.[NX3;H2,H1;!$(NC=O):5]>>[#6:1][S:2](=[O:3])(=[O:4])[N:5]",
            {}, {"Cl": 1.0}, "base:mild", False, 273.15, 363.15, 0.086, 0.94, -64.0, True,
            {"priority": 260},
        ),
        (
            "通用磺酸酯 (OTs/OMs) 胺类 SN2 亲核取代 (RDKit 推演)",
            "[CX4;H3,H2,H1:1][O:2][S:3](=[O:4])(=[O:5])[#6:6].[NX3;H2,H1;!$(NC=O):7]>>[C:1][N:7].[OH1:2][S:3](=[O:4])(=[O:5])[#6:6]",
            {}, {}, None, False, 303.15, 413.15, 0.064, 0.91, -46.0, False,
            {"priority": 145},
        ),
        (
            "通用磺酸酯 (OTs/OMs) 氰化钠 SN2 制腈 (RDKit 推演)",
            "[CX4;H3,H2:1][O:2][S:3](=[O:4])(=[O:5])[#6:6]>>[C:1]C#N.([O-:2][S:3](=[O:4])(=[O:5])[#6:6].[Na+])",
            {"[C-]#N.[Na+]": 1.0}, {}, None, False, 313.15, 413.15, 0.066, 0.92, -52.0, False,
            {"priority": 145},
        ),
        (
            "通用磺酸酯 (OTs/OMs) 叠氮化钠 SN2 制叠氮 (RDKit 推演)",
            "[CX4;H3,H2,H1:1][O:2][S:3](=[O:4])(=[O:5])[#6:6]>>[C:1]N=[N+]=[N-].([O-:2][S:3](=[O:4])(=[O:5])[#6:6].[Na+])",
            {"[N-]=[N+]=[N-].[Na+]": 1.0}, {}, None, False, 313.15, 403.15, 0.068, 0.93, -48.0, False,
            {"priority": 145},
        ),
        (
            "通用磺酸酯 (OTs/OMs) Finkelstein 卤代 (NaI -> R-I / RDKit 推演)",
            "[CX4;H3,H2,H1:1][O:2][S:3](=[O:4])(=[O:5])[#6:6]>>[C:1]I.([O-:2][S:3](=[O:4])(=[O:5])[#6:6].[Na+])",
            {"[I-].[Na+]": 1.0}, {}, None, False, 303.15, 383.15, 0.070, 0.93, -44.0, False,
            {"priority": 145},
        ),
        (
            "通用磺酸酯 (OTs/OMs) 强碱 E2 消除制烯烃 (RDKit 推演)",
            "[CX4;H1,H2,H3:1][CX4;!r3:2][O:3][S:4](=[O:5])(=[O:6])[#6:7]>>[C:1]=[C:2].([O-:3][S:4](=[O:5])(=[O:6])[#6:7].[K+])",
            {"CC(C)(C)[O-].[K+]": 1.0}, {"CC(C)(C)O": 1.0}, None, True, 313.15, 403.15, 0.064, 0.90, -40.0, False,
            {"priority": 142},
        ),
    ])

    # ---- C. 完整保护基闭环补全（TMS/THP/Bn/仲胺Boc/叔丁酯/酰基保护） ----
    extra.extend([
        (
            "通用 TMS 硅醚酸催化水解脱保护 (RDKit 推演)",
            "[#6:1]O[Si](C)(C)C>>[#6:1]O",
            {"O": 1.0}, {"C[Si](C)(C)O": 1.0}, "acid:general", False, 273.15, 343.15, 0.088, 0.96, -36.0, False,
            {"priority": 220},
        ),
        (
            "通用 TMS 硅醚 TBAF 氟离子脱保护 (RDKit 推演)",
            "[#6:1]O[Si](C)(C)C>>[#6:1]O",
            {"CCCC[N+](CCCC)(CCCC)CCCC.[F-]": 1.0, "O": 1.0},
            {"C[Si](C)(C)F": 1.0, "CCCC[N+](CCCC)(CCCC)CCCC.[OH-]": 1.0},
            None, False, 273.15, 338.15, 0.090, 0.97, -64.0, False,
            {"priority": 225},
        ),
        (
            "通用 THP 醚酸催化水解脱保护再生醇 (RDKit 推演)",
            "[#6:1]OC1CCCCO1>>[#6:1]O",
            {"O": 1.0}, {"O=CCCCCO": 1.0}, "acid:hydrolysis", False, 293.15, 363.15, 0.072, 0.94, -22.0, False,
            {"priority": 220},
        ),
        (
            "通用苄基醚 (OBn) Pd/C 催化氢解脱保护制醇/酚 (RDKit 推演)",
            "[#6;!$(C=O):1]O[CH2]c2ccccc2>>[#6:1]O",
            {"[H][H]": 1.0}, {"Cc1ccccc1": 1.0}, "cat:pd", False, 293.15, 373.15, 0.068, 0.95, -94.0, False,
            {"priority": 220},
        ),
        (
            "通用仲胺 Boc 保护 (Boc2O / RDKit 推演)",
            "[#6;!$(C=O):1][NH1:2][#6;!$(C=O):3]>>[#6:1][N:2]([#6:3])C(=O)OC(C)(C)C",
            {"CC(C)(C)OC(=O)OC(=O)OC(C)(C)C": 1.0}, {"CC(C)(C)O": 1.0, "O=C=O": 1.0}, None, False, 293.15, 355.15, 0.064, 0.93, -38.0, True,
            {"priority": 220},
        ),
        (
            "通用仲胺 N-Boc 酸解脱保护 (TFA / HCl / RDKit 推演)",
            "[#6:1][NX3;H0:2]([#6:3])C(=O)OC(C)(C)C>>[#6:1][NH1:2][#6:3]",
            {}, {"C=C(C)C": 1.0, "O=C=O": 1.0}, "acid:general", False, 288.15, 355.15, 0.074, 0.95, -24.0, True,
            {"priority": 225},
        ),
        (
            "通用羧酸叔丁酯酸解脱保护成羧酸 (TFA / HCl / RDKit 推演)",
            "[#6:1][C:2](=[O:3])OC(C)(C)C>>[#6:1][C:2](=[O:3])O",
            {}, {"C=C(C)C": 1.0}, "acid:general", False, 288.15, 355.15, 0.072, 0.95, -18.0, True,
            {"priority": 220},
        ),
        (
            "通用 Cbz (苄氧羰基) 保护胺 Pd/C 氢解脱保护 (RDKit 推演)",
            "[#6:1][NX3;H1,H0:2]C(=O)OCc3ccccc3>>[#6:1][N:2]",
            {"[H][H]": 1.0}, {"Cc1ccccc1": 1.0, "O=C=O": 1.0}, "cat:pd", False, 293.15, 363.15, 0.070, 0.95, -96.0, True,
            {"priority": 225},
        ),
    ])

    # ---- D. 长线高频缺口转化（选择性酰化、还原胺化、脱氧还原、腈转化、酯胺解、香豆素） ----
    extra.extend([
        (
            "通用芳胺/脂肪胺乙酸酐选择性 N-乙酰化 (优先于酚羟基 / RDKit 推演)",
            "[#6;!$(C=O):1][NX3;H2,H1;!$(NC=O);!$(N=C):2]>>[#6:1][N:2]C(C)=O",
            {"CC(=O)OC(C)=O": 1.0}, {"CC(=O)O": 1.0}, None, False, 273.15, 373.15, 0.095, 0.95, -62.0, False,
            {"priority": 360},
        ),
        (
            "通用水杨醛与乙酸酐 Perkin 缩合内酯化制香豆素骨架 (RDKit 推演)",
            "[c:1]1([CH1:7]=O)[c:2]([OH1:8])[c:3][c:4][c:5][c:6]1>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[o:8]c(=O)c[c:7]2",
            {"CC(=O)OC(C)=O": 1.0}, {"CC(=O)O": 1.0, "O": 1.0}, "base:mild", False, 403.15, 483.15, 0.052, 0.84, -34.0, False,
            {"priority": 250},
        ),
        (
            "通用水杨醛与丙二酸二乙酯 Knoevenagel-内酯化制香豆素-3-甲酸乙酯 (RDKit 推演)",
            "[c:1]1([CH1:7]=O)[c:2]([OH1:8])[c:3][c:4][c:5][c:6]1>>CCOC(=O)c3[c:7][c:1]1[c:2]([c:3][c:4][c:5][c:6]1)[o:8]c3=O",
            {"CCOC(=O)CC(=O)OCC": 1.0}, {"CCO": 1.0, "O": 1.0}, "base:mild", False, 323.15, 403.15, 0.062, 0.91, -42.0, False,
            {"priority": 265},
        ),
        (
            "通用醛/酮与伯/仲胺催化加氢一锅还原胺化 (H2 / Pd-C / RDKit 推演)",
            "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):2]=O.[NX3;H2,H1;!$(NC=O):3]>>[#6:1][CH1:2][N:3]",
            {"[H][H]": 1.0}, {"O": 1.0}, "cat:pd", False, 293.15, 383.15, 0.062, 0.91, -86.0, False,
            {"priority": 210},
        ),
        (
            "通用芳基酮 Clemmensen 脱氧还原成烷基芳烃 (Zn / HCl / RDKit 推演)",
            "[c:1][C:2](=O)[#6:3]>>[c:1][CH2:2][#6:3]",
            {"[Zn]": 2.0, "Cl": 4.0}, {"Cl[Zn]Cl": 2.0, "O": 1.0}, None, False, 333.15, 413.15, 0.056, 0.88, -165.0, False,
            {"priority": 215},
        ),
        (
            "通用醛/酮 Wolff-Kishner 碱催化肼脱氧还原成烷烃 (N2H4 / KOH / RDKit 推演)",
            "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):2]=O>>[#6:1][CH2:2]",
            {"NN": 1.0}, {"N#N": 1.0, "O": 1.0}, "base:strong", False, 413.15, 503.15, 0.052, 0.89, -142.0, True,
            {"priority": 215},
        ),
        (
            "通用腈类催化加氢还原成伯胺 (H2 / Raney Ni 或 Pd-C / RDKit 推演)",
            "[#6:1][C:2]#[N:3]>>[#6:1][CH2:2][NH2:3]",
            {"[H][H]": 2.0}, {}, "cat:pd", False, 303.15, 413.15, 0.058, 0.90, -124.0, False,
            {"priority": 195},
        ),
        (
            "通用腈类强酸催化彻底水解成羧酸 (H2O / HCl / RDKit 推演)",
            "[#6:1][C:2]#[N:3]>>[#6:1][C:2](=O)O",
            {"O": 2.0, "Cl": 1.0}, {"[Cl-].[NH4+]": 1.0}, None, False, 353.15, 433.15, 0.048, 0.89, -68.0, False,
            {"priority": 150},
        ),
        (
            "通用羧酸酯直接氨解/胺解制酰胺 (RDKit 推演)",
            "[#6:1][C:2](=[O:3])[O:4][#6:5].[NX3;H3,H2,H1;!$(NC=O):6]>>[#6:1][C:2](=[O:3])[N:6].[OH1:4][#6:5]",
            {}, {}, None, False, 373.15, 453.15, 0.042, 0.86, -24.0, False,
            {"priority": 40},
        ),
        (
            "通用二氯甲基芳烃碱性水解制芳香醛 (Reimer/苄叉二氯水解 / RDKit 推演)",
            "[c:1][CH1:2](Cl)Cl>>[c:1][CH1:2]=O",
            {"[Na+].[OH-]": 2.0}, {"[Cl-].[Na+]": 2.0, "O": 1.0}, None, False, 333.15, 413.15, 0.056, 0.88, -82.0, False,
            {"priority": 160},
        ),
        (
            "通用甲苯类侧链中性 KMnO4 氧化成芳甲酸钾 (ArCH3 + 2 KMnO4 -> ArCOOK + 2 MnO2 + KOH + H2O / RDKit 推演)",
            "[c:1][CH3]>>([c:1]C(=O)[O-].[K+])",
            {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0}, {"O=[Mn]=O": 2.0, "[K+].[OH-]": 1.0, "O": 1.0},
            None, False, 333.15, 423.15, 0.042, 0.88, -285.0, False,
            {"priority": 165},
        ),
        (
            "通用卤代烷 (R-Cl) 与伯/仲胺 SN2 亲核烷基化制胺 (利多卡因等 / RDKit 推演)",
            "[CX4;H3,H2,H1:1]Cl.[NX3;H2,H1;!$(NC=O):2]>>[C:1][N:2]",
            {}, {"Cl": 1.0}, None, False, 303.15, 413.15, 0.062, 0.90, -48.0, False,
            {"priority": 150},
        ),
        (
            "通用卤代烷 (R-Br) 与伯/仲胺 SN2 亲核烷基化制胺 (RDKit 推演)",
            "[CX4;H3,H2,H1:1]Br.[NX3;H2,H1;!$(NC=O):2]>>[C:1][N:2]",
            {}, {"Br": 1.0}, None, False, 293.15, 403.15, 0.068, 0.92, -52.0, False,
            {"priority": 152},
        ),
        (
            "通用卤代烷 (R-I) 与伯/仲胺 SN2 亲核烷基化制胺 (RDKit 推演)",
            "[CX4;H3,H2,H1:1]I.[NX3;H2,H1;!$(NC=O):2]>>[C:1][N:2]",
            {}, {"I": 1.0}, None, False, 283.15, 393.15, 0.072, 0.93, -55.0, False,
            {"priority": 154},
        ),
    ])

    # ---- E. 分子内关环模板族（带 cyclization=True 环大小 3/4/5/6/7 门控校验） ----
    extra.extend([
        (
            "通用羟基酸酸催化分子内酯化关环制内酯 (5/6元环 / RDKit 推演)",
            "([#6:1][C:2](=[O:3])[OH1:4].[CX4:5][OH1:6])>>[#6:1][C:2](=[O:3])[O:6][C:5]",
            {}, {"O": 1.0}, "acid:fischer_esterification", False, 313.15, 423.15, 0.072, 0.93, -24.0, False,
            {"cyclization": True, "allowed_rings": (5, 6, 7), "priority": 310},
        ),
        (
            "通用氨基酸热脱水分子内酰胺化关环制内酰胺 (5/6元环 / RDKit 推演)",
            "([#6:1][C:2](=[O:3])[OH1:4].[CX4:5][NX3;H2,H1;!$(NC=O):6])>>[#6:1][C:2](=[O:3])[N:6][C:5]",
            {}, {"O": 1.0}, None, False, 373.15, 473.15, 0.064, 0.91, -32.0, False,
            {"cyclization": True, "allowed_rings": (5, 6, 7), "priority": 305},
        ),
        (
            "通用 1,5/1,6-二酮分子内羟醛缩合脱水制环烯酮 (Robinson 增环 / RDKit 推演)",
            "([#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):2]=O.[CX4;H2,H3:3][C;!$(C(O)=O):4]=O)>>[#6:1][C:2]=[C:3][C:4]=O",
            {}, {"O": 1.0}, "base:strong", False, 303.15, 398.15, 0.068, 0.90, -34.0, False,
            {"cyclization": True, "allowed_rings": (5, 6), "priority": 315},
        ),
        (
            "通用芳基烷酰氯 AlCl3 分子内 Friedel-Crafts 酰基化制环酮 (茚酮/四氢萘酮 / RDKit 推演)",
            "([cH1:1]~[c:2].[CX4:3][C:4](=[O:5])Cl)>>[c:1]([C:4](=[O:5])[C:3])~[c:2]",
            {}, {"Cl": 1.0}, "cat:lewis_fc", True, 273.15, 363.15, 0.072, 0.91, -68.0, True,
            {"cyclization": True, "allowed_rings": (5, 6), "priority": 320},
        ),
        (
            "通用邻苯二胺与羧酸缩合关环制苯并咪唑 (RDKit 推演)",
            "[c:1]1([NH2:7])[c:2]([NH2:8])[c:3][c:4][c:5][c:6]1.[#6:9][C:10](=O)[OH1]>>[c:1]12[nH:7][c:10]([#6:9])[n:8][c:2]1[c:3][c:4][c:5][c:6]2",
            {}, {"O": 2.0}, "acid:general", False, 353.15, 443.15, 0.062, 0.91, -56.0, False,
            {"priority": 265},
        ),
        (
            "通用邻氨基苯酚与羧酸缩合关环制苯并噁唑 (RDKit 推演)",
            "[c:1]1([NH2:7])[c:2]([OH1:8])[c:3][c:4][c:5][c:6]1.[#6:9][C:10](=O)[OH1]>>[c:1]12[n:7][c:10]([#6:9])[o:8][c:2]1[c:3][c:4][c:5][c:6]2",
            {}, {"O": 2.0}, "acid:general", False, 363.15, 453.15, 0.058, 0.89, -48.0, False,
            {"priority": 265},
        ),
    ])

    for m_name, _m_ion, m_oh, m_cl, m_br, m_i in metals:
        for x_sym, mx_salt in (("Br", m_br), ("Cl", m_cl), ("I", m_i)):
            extra.append((
                f"通用卤代醇/卤代酚分子内 Williamson 关环制环醚 ({m_name}OH / R-{x_sym} / 3/5/6元环 / RDKit 推演)",
                f"([#6;!$(C=O):1][OH1:2].[CX4;H2,H1:3]{x_sym})>>[#6:1][O:2][C:3]",
                {m_oh: 1.0}, {mx_salt: 1.0, "O": 1.0}, None, False, 293.15, 393.15, 0.070, 0.91, -56.0, False,
                {"cyclization": True, "allowed_rings": (3, 5, 6), "priority": 310},
            ))
            extra.append((
                f"通用卤代胺分子内亲核关环制氮杂环 ({m_name}OH / R-{x_sym} / 3/5/6元环 / RDKit 推演)",
                f"([CX4:1][NX3;H2,H1;!$(NC=O):2].[CX4;H2,H1:3]{x_sym})>>[C:1][N:2][C:3]",
                {m_oh: 1.0}, {mx_salt: 1.0, "O": 1.0}, None, False, 293.15, 393.15, 0.072, 0.92, -60.0, False,
                {"cyclization": True, "allowed_rings": (3, 5, 6), "priority": 310},
            ))

    return extra


def _build_p2_mechanism_templates():
    """P2 全机理与试剂同族等价补齐模板：
    1) 试剂族等价全闭环（LiOH/KOH/K2CO3/Na2CO3/H2SO4/KCN 消除硬编码断裂）
    2) 羧酸衍生物全互变（草酰氯/PCl5/PCl3、酰氯+NH3/H2O/羧酸盐、酸酐加热/碱醇解、酰胺碱水解、酯氨解/酯交换、腈部分水解）
    3) 氧化与还原选择性（NaClO、Ag2O、NaBH4 还原酰氯/亚胺、Pd/C 氢化亚胺/醛酮/叠氮、SnCl2 还原硝基、LiAlH4 还原环氧化物）
    4) 羰基/烯胺/肟/腙（肼成腙、醛肟脱水成腈、Stork 烯胺烷基化+亚胺盐水解）
    5) 烯烃/炔烃/环氧化物全闭环（O3/Zn 臭氧化、OsO4/H2O2 与冷稀 KMnO4 双羟化、邻二卤双消除制炔、环氧化物全开环）
    6) Grignard / Wittig / Diels-Alder 上下游补齐（Grignard+酯/腈、R3P+RX 制季鏻盐、季鏻盐+强碱制叶立德、环二烯室温 DA）
    7) 芳香族/卤代/醚裂解/杂环（计量 CuBr/CuCN Sandmeyer、重氮盐 H3PO2/H3PO3 脱氨基、醚 HBr/BBr3 裂解、醇 HCl、酮酸催化 α-溴代、NBS 苄基/烯丙基溴代、叔胺季铵化、Gabriel 两步、吡唑/异噁唑/喹啉/噻唑）
    """
    extra = []
    metals = [
        ("Na", "[Na+]", "[Na+].[OH-]", "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]"),
        ("K", "[K+]", "[K+].[OH-]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]"),
        ("Li", "[Li+]", "[Li+].[OH-]", "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]"),
    ]

    # ---- 1. 试剂同族等价扩展 ----
    # 酯 LiOH 皂化 & 羧酸 LiOH 中和
    extra.extend([
        (
            "通用酯 LiOH 温和碱催化皂化水解 (RDKit 推演)",
            "[C;!$(C(N)=O);!$(C(O)(O)=O):1](=[O:2])[O:3][#6;!$(C=O):4]>>[C:1](=[O:2])[O-].[O:3][#6:4]",
            {"[Li+].[OH-]": 1.0}, {}, None, False, 293.15, 423.15, 0.052, 0.94, -32.0, False,
            {"priority": 135},
        ),
        (
            "通用羧酸与 LiOH 中和成盐 (RDKit 推演)",
            "[C:1](=[O:2])[OH]>>[C:1](=[O:2])[O-]",
            {"[Li+].[OH-]": 1.0}, {"O": 1.0}, None, False, 273.15, 390.15, 0.14, 0.98, -52.0, False,
            {"priority": 140},
        ),
    ])

    for m_name, m_ion, m_oh, m_cl, m_br, m_i in metals:
        m2so4 = "[Na+].[Na+].[O-]S(=O)(=O)[O-]" if m_ion == "[Na+]" else f"O=S(=O)([O-])[O-].{m_ion}.{m_ion}"
        # 羧酸盐 H2SO4 酸化游离 (2 RCOOM + H2SO4 -> 2 RCOOH + M2SO4)
        extra.append((
            f"通用羧酸{m_name}盐硫酸酸化游离 (2 RCOO{m_name} + H2SO4 / RDKit 推演)",
            f"([#6:1][C:2](=[O:3])[O-:4].{m_ion})>>[#6:1][C:2](=[O:3])[OH1+0:4]",
            {"O=S(=O)(O)O": 1.0}, {m2so4: 1.0}, None, False, 263.15, 383.15, 0.14, 0.99, -46.0, False,
            {"salt_ok": True, "sub_coeff": 2.0, "prod_coeff": 2.0, "priority": 145},
        ))
        # 酰胺碱水解（伯酰胺 & 仲/叔酰胺）
        extra.append((
            f"通用伯酰胺 {m_name}OH 碱催化水解成羧酸盐 (RDKit 推演)",
            f"[#6:1][C:2](=[O:3])[NH2]>>([#6:1][C:2](=[O:3])[O-].{m_ion})",
            {m_oh: 1.0}, {"N": 1.0}, None, False, 353.15, 463.15, 0.036, 0.88, -28.0, True,
            {"priority": 130},
        ))
        extra.append((
            f"通用仲/叔酰胺 {m_name}OH 碱催化水解成羧酸盐与胺 (RDKit 推演)",
            f"[#6:1][C:2](=[O:3])[NX3;H1,H0:4]([#6:5])>>([#6:1][C:2](=[O:3])[O-].{m_ion}).[N:4][#6:5]",
            {m_oh: 1.0}, {}, None, False, 353.15, 463.15, 0.034, 0.87, -26.0, False,
            {"priority": 130},
        ))
        # 酚与 KOH / LiOH 成酚盐
        if m_name in ("K", "Li"):
            extra.append((
                f"通用酚与 {m_name}OH 中和成酚{m_name}盐 (RDKit 推演)",
                f"[c:1][OH1]>>([c:1][O-].{m_ion})",
                {m_oh: 1.0}, {"O": 1.0}, None, False, 273.15, 390.15, 0.12, 0.96, -38.0, False,
                {"priority": 120},
            ))
        # 卤代烷水解 (KOH / LiOH) & 仲叔卤代烷 E2 消除 (KOH / NaOH)
        for x_sym, mx_salt in (("Br", m_br), ("Cl", m_cl), ("I", m_i)):
            if m_name in ("K", "Li"):
                extra.append((
                    f"通用卤代烷 {m_name}OH 亲核水解成醇 (R-{x_sym} / RDKit 推演)",
                    f"[CX4;H3,H2:1]{x_sym}>>[C:1]O",
                    {m_oh: 1.0}, {mx_salt: 1.0}, None, False, 323.15, 413.15, 0.052, 0.87, -28.0, False,
                    {"priority": 115},
                ))
            if m_name in ("K", "Na"):
                extra.append((
                    f"通用仲/叔卤代烷 {m_name}OH 热消除 E2 制烯烃 (R-{x_sym} / RDKit 推演)",
                    f"[CX4;H1,H2,H3:1][CX4;H1,H0;!r3:2]{x_sym}>>[C:1]=[C:2]",
                    {m_oh: 1.0}, {mx_salt: 1.0, "O": 1.0}, None, False, 333.15, 433.15, 0.058, 0.88, -22.0, False,
                    {"priority": 125},
                ))

    # 碳酸钾 / 碳酸钠：羧酸中和 & 胺盐游离
    for m_name, m_ion, m2co3, m_cl, m_br in (
        ("K", "[K+]", "O=C([O-])[O-].[K+].[K+]", "[Cl-].[K+]", "[Br-].[K+]"),
        ("Na", "[Na+]", "O=C([O-])[O-].[Na+].[Na+]", "[Cl-].[Na+]", "[Br-].[Na+]"),
    ):
        extra.append((
            f"通用羧酸与碳酸{m_name}中和成盐 (2 RCOOH + {m_name}2CO3 / RDKit 推演)",
            f"[#6:1][C:2](=[O:3])[OH1]>>([#6:1][C:2](=[O:3])[O-].{m_ion})",
            {m2co3: 1.0}, {"O": 1.0, "O=C=O": 1.0}, None, False, 273.15, 390.15, 0.13, 0.98, -42.0, True,
            {"sub_coeff": 2.0, "prod_coeff": 2.0, "priority": 140},
        ))
        for x_name, x_ion, mx_salt in (("Cl", "[Cl-]", m_cl), ("Br", "[Br-]", m_br)):
            for nh_tag, nh_in, nh_out in (("伯胺", "NH3+", "NH2+0"), ("仲胺", "NH2+;X4", "NH1+0"), ("叔胺", "NH1+;X4", "NH0+0"), ("杂芳胺", "nH1+", "nH0+0")):
                extra.append((
                    f"通用{nh_tag}{x_name}盐碳酸{m_name}温和碱化游离 (RDKit 推演)",
                    f"([{nh_in}:1].{x_ion})>>[{nh_out}:1]",
                    {m2co3: 1.0}, {mx_salt: 2.0, "O": 1.0, "O=C=O": 1.0}, None, False, 273.15, 373.15, 0.13, 0.98, -36.0, True,
                    {"salt_ok": True, "sub_coeff": 2.0, "prod_coeff": 2.0, "priority": 169},
                ))

    # KCN 卤代烷氰化 (补齐原仅有 NaCN)
    for x_sym, kx_salt in (("Br", "[Br-].[K+]"), ("Cl", "[Cl-].[K+]"), ("I", "[I-].[K+]")):
        extra.append((
            f"通用卤代烷 KCN 亲核氰化增碳 (R-{x_sym} / RDKit 推演)",
            f"[CX4;H3,H2,H1:1]{x_sym}>>[C:1]C#N",
            {"[C-]#N.[K+]": 1.0}, {kx_salt: 1.0}, None, False, 313.15, 423.15, 0.062, 0.90, -40.0, False,
            {"priority": 135},
        ))

    # ---- 2. 羧酸衍生物全闭环 ----
    extra.extend([
        (
            "通用羧酸草酰氯 ((COCl)2) 温和酰氯化 (RDKit 推演)",
            "[C:1](=[O:2])[OH1]>>[C:1](=[O:2])Cl",
            {"O=C(Cl)C(=O)Cl": 1.0}, {"[C-]#[O+]": 1.0, "O=C=O": 1.0, "Cl": 1.0}, None, True, 273.15, 363.15, 0.085, 0.95, -48.0, True,
            {"priority": 230},
        ),
        (
            "通用羧酸五氯化磷 (PCl5) 酰氯化 (RDKit 推演)",
            "[C:1](=[O:2])[OH1]>>[C:1](=[O:2])Cl",
            {"ClP(Cl)(Cl)(Cl)Cl": 1.0}, {"O=P(Cl)(Cl)Cl": 1.0, "Cl": 1.0}, None, True, 293.15, 393.15, 0.075, 0.92, -55.0, True,
            {"priority": 220},
        ),
        (
            "通用羧酸三氯化磷 (PCl3) 酰氯化 (3 RCOOH + PCl3 / RDKit 推演)",
            "[C:1](=[O:2])[OH1]>>[C:1](=[O:2])Cl",
            {"ClP(Cl)Cl": 1.0}, {"O=[PH](O)O": 1.0}, None, True, 303.15, 393.15, 0.065, 0.89, -46.0, False,
            {"sub_coeff": 3.0, "prod_coeff": 3.0, "priority": 215},
        ),
        (
            "通用酰氯与氨气/液氨氨解制伯酰胺 (RDKit 推演)",
            "[C:1](=[O:2])Cl>>[C:1](=[O:2])N",
            {"N": 1.0}, {"Cl": 1.0}, None, True, 253.15, 363.15, 0.12, 0.96, -72.0, True,
            {"priority": 360},
        ),
        (
            "通用酰氯遇水剧烈水解回羧酸 (RDKit 推演)",
            "[C:1](=[O:2])Cl>>[C:1](=[O:2])O",
            {"O": 1.0}, {"Cl": 1.0}, None, False, 263.15, 373.15, 0.14, 0.98, -78.0, True,
            {"priority": 310},
        ),
        (
            "通用酰氯与羧酸钠盐缩合制酸酐 (RDKit 推演)",
            "[C:1](=[O:2])Cl.([C:3](=[O:4])[O-:5].[Na+])>>[C:1](=[O:2])[O+0:5][C:3](=[O:4])",
            {}, {"[Cl-].[Na+]": 1.0}, None, True, 273.15, 373.15, 0.082, 0.92, -54.0, False,
            {"salt_ok": True, "priority": 260},
        ),
        (
            "通用酰氯与羧酸钾盐缩合制酸酐 (RDKit 推演)",
            "[C:1](=[O:2])Cl.([C:3](=[O:4])[O-:5].[K+])>>[C:1](=[O:2])[O+0:5][C:3](=[O:4])",
            {}, {"[Cl-].[K+]": 1.0}, None, True, 273.15, 373.15, 0.082, 0.92, -54.0, False,
            {"salt_ok": True, "priority": 260},
        ),
        (
            "通用开链酸酐加热/弱碱促进醇解或酚解成酯 (RDKit 推演)",
            "[C;!R:1](=[O:2])[O;!R:5][C;!R:6](=[O:7]).[O;H1;!$(OC=O):3][#6:4]>>[C:1](=[O:2])[O:3][#6:4].[C:6](=[O:7])[O:5]",
            {}, {}, None, False, 313.15, 433.15, 0.055, 0.89, -34.0, False,
            {"priority": 135},
        ),
        (
            "通用羧酸酯氨解制伯酰胺 (NH3 / RDKit 推演)",
            "[#6:1][C:2](=[O:3])[O:4][#6;!$(C=O):5]>>[#6:1][C:2](=[O:3])N.[OH1:4][#6:5]",
            {"N": 1.0}, {}, None, False, 313.15, 423.15, 0.052, 0.88, -26.0, False,
            {"priority": 130},
        ),
        (
            "通用酸催化酯交换反应 (RCOOR' + R''OH / RDKit 推演)",
            "[#6:1][C:2](=[O:3])[O:4][CX4:5].[CX4:6][OH1:7]>>[#6:1][C:2](=[O:3])[O:7][C:6].[OH1:4][C:5]",
            {}, {}, "acid:fischer_esterification", False, 333.15, 433.15, 0.042, 0.85, -4.0, False,
            {"priority": 125},
        ),
        (
            "通用碱催化酯交换反应 (RCOOR' + R''OH / RDKit 推演)",
            "[#6:1][C:2](=[O:3])[O:4][CX4:5].[CX4:6][OH1:7]>>[#6:1][C:2](=[O:3])[O:7][C:6].[OH1:4][C:5]",
            {}, {}, "base:strong", False, 323.15, 423.15, 0.046, 0.86, -4.0, False,
            {"priority": 125},
        ),
        (
            "通用有机腈强酸控制部分水解制伯酰胺 (RDKit 推演)",
            "[#6:1][C:2]#[N:3]>>[#6:1][C:2](=O)[NH2:3]",
            {"O": 1.0}, {}, "acid:hydrolysis", False, 313.15, 368.15, 0.050, 0.88, -42.0, False,
            {"priority": 148},
        ),
    ])

    # ---- 3. 氧化与还原选择性补齐 ----
    extra.extend([
        (
            "通用仲醇次氯酸钠 (NaClO) 温和绿色氧化成酮 (RDKit 推演)",
            "[#6:1][CH1:2]([#6:3])[OH1]>>[#6:1][C:2](=O)[#6:3]",
            {"[Na+].[O-]Cl": 1.0}, {"[Cl-].[Na+]": 1.0, "O": 1.0}, None, False, 273.15, 343.15, 0.064, 0.91, -110.0, False,
            {"priority": 160},
        ),
        (
            "通用醛氧化银 (Ag2O 离子式) 温和选择性氧化成羧酸 (RDKit 推演)",
            "[#6:1][CH1:2]=O>>[#6:1][C:2](=O)O",
            {"[Ag+].[Ag+].[O-2]": 1.0}, {"[Ag]": 2.0}, None, False, 293.15, 373.15, 0.060, 0.92, -88.0, False,
            {"priority": 175},
        ),
        (
            "通用酰氯 NaBH4 还原制伯醇 (2 RCOCl + NaBH4 + 4 H2O / RDKit 推演)",
            "[#6:1][C:2](=O)Cl>>[#6:1][CH2:2]O",
            {"[BH4-].[Na+]": 1.0, "O": 4.0}, {"O[B-](O)(O)O.[Na+]": 1.0, "Cl": 2.0}, None, False, 268.15, 343.15, 0.088, 0.93, -180.0, False,
            {"sub_coeff": 2.0, "prod_coeff": 2.0, "priority": 240},
        ),
        (
            "通用亚胺 NaBH4 还原制仲胺 (4 R2C=NR' + NaBH4 + 4 H2O / RDKit 推演)",
            "[#6:1][C:2]=[NX2:3][#6:4]>>[#6:1][C:2][NH1:3][#6:4]",
            {"[BH4-].[Na+]": 1.0, "O": 4.0}, {"O[B-](O)(O)O.[Na+]": 1.0}, None, False, 273.15, 353.15, 0.082, 0.94, -196.0, False,
            {"sub_coeff": 4.0, "prod_coeff": 4.0, "priority": 210},
        ),
        (
            "通用亚胺催化加氢还原制仲胺 (H2 / Pd-C / RDKit 推演)",
            "[#6:1][C:2]=[NX2:3][#6:4]>>[#6:1][C:2][NH1:3][#6:4]",
            {"[H][H]": 1.0}, {}, "cat:pd", False, 288.15, 393.15, 0.070, 0.94, -78.0, False,
            {"priority": 205},
        ),
        (
            "通用醛/酮催化加氢还原制醇 (H2 / Pd-C / RDKit 推演)",
            "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):2]=O>>[#6:1][C:2]O",
            {"[H][H]": 1.0}, {}, "cat:pd", False, 293.15, 413.15, 0.042, 0.93, -68.0, False,
            {"priority": -15},
        ),
        (
            "通用芳基硝基 SnCl2/HCl 温和选择性还原制芳胺 (RDKit 推演)",
            "[c:1][N+](=O)[O-]>>[c:1]N",
            {"Cl[Sn]Cl": 3.0, "Cl": 6.0}, {"Cl[Sn](Cl)(Cl)Cl": 3.0, "O": 2.0}, None, False, 313.15, 393.15, 0.068, 0.93, -245.0, False,
            {"priority": 210},
        ),
        (
            "通用有机叠氮化物 Pd/C 催化氢化还原制伯胺 (RDKit 推演)",
            "[#6:1][N:2]=[N+]=[N-]>>[#6:1][NH2:2]",
            {"[H][H]": 1.0}, {"N#N": 1.0}, "cat:pd", False, 283.15, 363.15, 0.075, 0.95, -165.0, True,
            {"priority": 230},
        ),
        (
            "通用环氧化物 LiAlH4 无水还原开环第一步 (进攻位阻小端 / RDKit 推演)",
            "[CX4:1]1[CX4:2][OX2:3]1>>([C:1][C:2][O:3][AlH3-].[Li+])",
            {"[AlH4-].[Li+]": 1.0}, {}, None, True, 263.15, 353.15, 0.080, 0.94, -108.0, False,
            {"priority": 225, "regio": ("less_substituted", 1)},
        ),
        (
            "通用烷氧基铝氢三锂遇水水解游离醇 (LiAlH4 环氧化物还原后处理 / RDKit 推演)",
            "([#6:1][O:2][AlH3-].[Li+])>>[#6:1][OH1:2]",
            {"O": 4.0}, {"[Li+].[OH-]": 1.0, "[OH][Al]([OH])[OH]": 1.0, "[H][H]": 3.0}, None, False, 253.15, 363.15, 0.14, 0.97, -155.0, True,
            {"salt_ok": True, "priority": 255},
        ),
    ])

    # ---- 4. 羰基缩合、烯胺、肟、腙 ----
    extra.extend([
        (
            "通用醛/酮与肼缩合制腙 (RDKit 推演)",
            "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]);!$(C(=O)Cl):2]=O>>[#6:1][C:2]=NN",
            {"NN": 1.0}, {"O": 1.0}, None, False, 273.15, 383.15, 0.068, 0.92, -32.0, False,
            {"priority": 185},
        ),
        (
            "通用醛肟乙酸酐脱水制有机腈 (RDKit 推演)",
            "[#6:1][CH1:2]=[NX2:3][OH1]>>[#6:1][C:2]#[N:3]",
            {"CC(=O)OC(C)=O": 1.0}, {"CC(=O)O": 2.0}, None, False, 343.15, 433.15, 0.060, 0.91, -48.0, False,
            {"priority": 210},
        ),
        (
            "通用醛肟 SOCl2 脱水制有机腈 (RDKit 推演)",
            "[#6:1][CH1:2]=[NX2:3][OH1]>>[#6:1][C:2]#[N:3]",
            {"O=S(Cl)Cl": 1.0}, {"O=S=O": 1.0, "Cl": 2.0}, None, True, 293.15, 373.15, 0.068, 0.92, -62.0, True,
            {"priority": 215},
        ),
        (
            "通用亚胺酸催化水解回羰基与胺 (RDKit 推演)",
            "[#6:1][C:2]=[NX2:3][#6:4]>>[#6:1][C:2]=O.[NH2:3][#6:4]",
            {"O": 1.0}, {}, "acid:hydrolysis", False, 293.15, 383.15, 0.060, 0.93, 14.0, False,
            {"priority": 150},
        ),
    ])
    for x_sym, hx, x_ion in (("Br", "Br", "[Br-]"), ("Cl", "Cl", "[Cl-]"), ("I", "I", "[I-]")):
        extra.append((
            f"通用 Stork 烯胺与卤代烷 (R-{x_sym}) 烷基化制亚胺盐 (无水第一步 / RDKit 推演)",
            f"[#6:1][C:2]([NX3;H0:3]([#6:4])[#6:5])=[CH1,CH2:6].[CX4;H3,H2,H1:7]{x_sym}>>([#6:1][C:2](=[N+:3]([#6:4])[#6:5])[C:6][C:7].{x_ion})",
            {}, {}, None, True, 303.15, 403.15, 0.066, 0.90, -56.0, False,
            {"priority": 225},
        ))
        extra.append((
            f"通用 Stork 烯胺与卤代烷 (R-{x_sym}) 一锅烷基化水解制 α-烷基酮 (RDKit 推演)",
            f"[#6:1][C:2]([NX3;H0:3]([#6:4])[#6:5])=[CH1,CH2:6].[CX4;H3,H2,H1:7]{x_sym}>>[#6:1][C:2](=O)[C:6][C:7].[NH1:3]([#6:4])[#6:5]",
            {"O": 1.0}, {hx: 1.0}, None, False, 313.15, 403.15, 0.064, 0.89, -62.0, False,
            {"priority": 220},
        ))
        extra.append((
            f"通用亚胺{x_sym}盐遇水水解制酮与仲胺盐 (Stork 后处理 / RDKit 推演)",
            f"([#6:1][C:2]=[N+:3]([#6:4])[#6:5].{x_ion})>>[#6:1][C:2]=O.([NH2+:3]([#6:4])[#6:5].{x_ion})",
            {"O": 1.0}, {}, None, False, 283.15, 373.15, 0.092, 0.96, -34.0, False,
            {"salt_ok": True, "priority": 230},
        ))

    # ---- 5. 烯烃、炔烃、环氧化物全闭环 ----
    extra.extend([
        (
            "通用开链烯低温臭氧化 Zn 还原断裂成醛酮 (O3/Zn / RDKit 推演)",
            "[C;!R:1]=[C;!R:2]>>[C:1]=O.[C:2]=O",
            {"O=[O+][O-]": 1.0, "[Zn]": 1.0}, {"[O-2].[Zn+2]": 1.0}, None, False, 188.15, 288.15, 0.072, 0.92, -215.0, False,
            {"priority": 205},
        ),
        (
            "通用环烯低温臭氧化 Zn 还原断裂成二羰基 (O3/Zn / RDKit 推演)",
            "([CH1;R:1]=[CH1;R:2])>>([CH1:1]=O.[CH1:2]=O)",
            {"O=[O+][O-]": 1.0, "[Zn]": 1.0}, {"[O-2].[Zn+2]": 1.0}, None, False, 188.15, 288.15, 0.072, 0.92, -215.0, False,
            {"priority": 205},
        ),
        (
            "通用烯烃 OsO4/H2O2 催化顺式双羟化制邻二醇 (RDKit 推演)",
            "[C:1]=[C:2]>>[C:1](O)[C:2](O)",
            {"OO": 1.0}, {}, "OsO4", False, 273.15, 338.15, 0.068, 0.94, -128.0, False,
            {"priority": 215},
        ),
        (
            "通用烯烃冷稀 KMnO4 顺式双羟化制邻二醇 (0-25°C / RDKit 推演)",
            "[C:1]=[C:2]>>[C:1](O)[C:2](O)",
            {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0, "O": 4.0}, {"O=[Mn]=O": 2.0, "[K+].[OH-]": 2.0},
            None, False, 268.15, 298.15, 0.064, 0.89, -185.0, False,
            {"sub_coeff": 3.0, "prod_coeff": 3.0, "priority": 205},
        ),
        (
            "通用邻二溴代烷 NaNH2 双消除制炔烃 (RDKit 推演)",
            "[CX4;H1,H2:1](Br)[CX4;H1,H2:2](Br)>>[C:1]#[C:2]",
            {"[NH2-].[Na+]": 2.0}, {"[Br-].[Na+]": 2.0, "N": 2.0}, None, True, 293.15, 423.15, 0.064, 0.90, -72.0, True,
            {"priority": 210},
        ),
        (
            "通用邻二氯代烷 NaNH2 双消除制炔烃 (RDKit 推演)",
            "[CX4;H1,H2:1](Cl)[CX4;H1,H2:2](Cl)>>[C:1]#[C:2]",
            {"[NH2-].[Na+]": 2.0}, {"[Cl-].[Na+]": 2.0, "N": 2.0}, None, True, 303.15, 433.15, 0.060, 0.88, -68.0, True,
            {"priority": 205},
        ),
        (
            "通用环氧化物酸催化水解开环制邻二醇 (RDKit 推演)",
            "[CX4:1]1[CX4:2][OX2:3]1>>[C:1](O)[C:2][OH1:3]",
            {"O": 1.0}, {}, "acid:general", False, 283.15, 373.15, 0.068, 0.93, -84.0, False,
            {"priority": 195},
        ),
        (
            "通用环氧化物碱催化醇解开环制 β-烷氧基醇 (进攻位阻小端 / RDKit 推演)",
            "[CX4:1]1[CX4:2][OX2:3]1.[#6;!$(C=O):4][OH1:5]>>[C:1]([O:5][#6:4])[C:2][OH1:3]",
            {}, {}, "base:strong", False, 293.15, 393.15, 0.062, 0.91, -78.0, False,
            {"priority": 190, "regio": ("less_substituted", 1)},
        ),
        (
            "通用环氧化物酸催化醇解开环制 β-烷氧基醇 (进攻取代高端 / RDKit 推演)",
            "[CX4:1]1[CX4:2][OX2:3]1.[#6;!$(C=O):4][OH1:5]>>[C:1]([O:5][#6:4])[C:2][OH1:3]",
            {}, {}, "acid:general", False, 293.15, 383.15, 0.060, 0.90, -76.0, False,
            {"priority": 188, "regio": ("more_substituted", 1)},
        ),
        (
            "通用环氧化物 NaCN 亲核开环制 β-羟基腈 (RDKit 推演)",
            "[CX4;H2:1]1[CX4:2][OX2:3]1>>[C:1](C#N)[C:2][OH1:3]",
            {"[C-]#N.[Na+]": 1.0, "O": 1.0}, {"[Na+].[OH-]": 1.0}, None, False, 293.15, 373.15, 0.064, 0.91, -82.0, False,
            {"priority": 192},
        ),
    ])
    for x_sym in ("Br", "Cl", "I"):
        extra.append((
            f"通用环氧化物 H{x_sym} 开环制 β-卤代醇 (RDKit 推演)",
            f"[CX4:1]1[CX4:2][OX2:3]1>>[C:1]({x_sym})[C:2][OH1:3]",
            {x_sym: 1.0}, {}, None, False, 268.15, 343.15, 0.080, 0.94, -92.0, False,
            {"priority": 200, "regio": ("more_substituted", 1)},
        ))

    # ---- 6. Grignard / Wittig / Diels-Alder 上下游补齐 ----
    extra.extend([
        (
            "通用格氏试剂与羧酸酯亲核酰基取代制酮 (1:1 第一步, 过量续加成得叔醇 / RDKit 推演)",
            "[#6:1][Mg][Br:9].[#6:2][C:3](=[O:4])[O:5][#6;!$(C=O):6]>>[#6:2][C:3](=[O:4])[#6:1].[#6:6][O:5][Mg][Br:9]",
            {}, {}, None, True, 253.15, 343.15, 0.076, 0.91, -74.0, False,
            {"priority": 225},
        ),
        (
            "通用格氏试剂与有机腈无水加成制亚胺溴化镁 (第一步, 加水即水解为酮 / RDKit 推演)",
            "[#6:1][Mg][Br:9].[#6:2][C:3]#[N:4]>>[#6:2][C:3](=[N:4][Mg][Br:9])[#6:1]",
            {}, {}, None, True, 273.15, 363.15, 0.074, 0.91, -72.0, False,
            {"priority": 222},
        ),
        (
            "通用亚胺溴化镁遇水水解制酮 (格氏+腈后处理 / RDKit 推演)",
            "[#6:2][C:3](=[N:4][Mg][Br:9])[#6:1]>>[#6:2][C:3](=O)[#6:1]",
            {"O": 2.0}, {"N": 1.0, "[Br-].[Mg+2].[OH-]": 1.0}, None, False, 268.15, 353.15, 0.12, 0.96, -86.0, False,
            {"priority": 235},
        ),
        (
            "通用格氏试剂与有机腈加成水解制酮 (RDKit 推演)",
            "[#6:1][Mg][Br:9].[#6:2][C:3]#N>>[#6:2][C:3](=O)[#6:1]",
            {"O": 2.0}, {"N": 1.0, "[Br-].[Mg+2].[OH-]": 1.0}, None, False, 283.15, 363.15, 0.068, 0.89, -110.0, False,
            {"priority": 220},
        ),
        (
            "通用环状共轭二烯低温/室温 Diels-Alder [4+2] 环加成 (环戊二烯等 / RDKit 推演)",
            "[C;R:1]=[C;R:2]-[C;R:3]=[C;R:4].[C:5]=[C:6]>>[C:1]1[C:2]=[C:3][C:4][C:5][C:6]1",
            {}, {}, None, False, 278.15, 430.15, 0.056, 0.91, -98.0, False,
            {"allow_self": True, "priority": 215},
        ),
    ])
    # 叔膦 + 卤代烷 -> 季鏻盐 + 季鏻盐强碱脱质子制磷叶立德 (Wittig 全链打通)
    for x_sym, x_ion in (("Br", "[Br-]"), ("Cl", "[Cl-]"), ("I", "[I-]")):
        extra.append((
            f"通用叔膦与卤代烷 (R-{x_sym}) 季鏻化制 Wittig 季鏻盐 (RDKit 推演)",
            f"[PX3:1]([#6:2])([#6:3])[#6:4].[CX4;H3,H2,H1:5]{x_sym}>>([P+:1]([#6:2])([#6:3])([#6:4])[C:5].{x_ion})",
            {}, {}, None, False, 303.15, 413.15, 0.064, 0.93, -64.0, False,
            {"priority": 220},
        ))
        for base_name, base_sm, byp_map, tmin, tmax, ws in (
            ("n-BuLi", "[Li][CH2]CCC", {"CCCC": 1.0, f"{x_ion}.[Li+]": 1.0}, 188.15, 313.15, True),
            ("t-BuOK", "CC(C)(C)[O-].[K+]", {"CC(C)(C)O": 1.0, f"{x_ion}.[K+]": 1.0}, 253.15, 353.15, True),
            ("NaH", "[H-].[Na+]", {"[H][H]": 1.0, f"{x_ion}.[Na+]": 1.0}, 263.15, 353.15, True),
            ("PhLi", "[Li][c]1ccccc1", {"c1ccccc1": 1.0, f"{x_ion}.[Li+]": 1.0}, 195.15, 313.15, True),
            ("NaOH", "[Na+].[OH-]", {"O": 1.0, f"{x_ion}.[Na+]": 1.0}, 273.15, 343.15, False),
        ):
            extra.append((
                f"通用季鏻{x_sym}盐 {base_name} 脱质子制 Wittig 磷叶立德 (RDKit 推演)",
                f"([CX4;H3,H2,H1:1][P+:2]([#6:3])([#6:4])[#6:5].{x_ion})>>[C:1]=[P+0:2]([#6:3])([#6:4])[#6:5]",
                {base_sm: 1.0}, byp_map, None, ws, tmin, tmax, 0.085, 0.94, -84.0, base_name == "NaH",
                {"salt_ok": True, "priority": 245},
            ))

    # ---- 7. 芳香族、卤代、醚裂解与经典杂环 ----
    extra.extend([
        (
            "通用重氮盐亚磷酸/次磷酸介质还原脱氨基成芳烃 (H3PO3 / RDKit 推演)",
            "([c:1][N+]#N.[Cl-])>>[cH1:1]",
            {"O=[PH](O)O": 1.0, "O": 1.0}, {"N#N": 1.0, "O=P(O)(O)O": 1.0, "Cl": 1.0}, None, False, 273.15, 343.15, 0.064, 0.89, -72.0, True,
            {"salt_ok": True, "priority": 218},
        ),
        (
            "通用芳基烷基醚 HBr 热裂解制酚与溴代烷 (RDKit 推演)",
            "[c:1]O[CX4:2]>>[c:1]O.[C:2]Br",
            {"Br": 1.0}, {}, None, False, 353.15, 443.15, 0.052, 0.91, -24.0, False,
            {"priority": 185},
        ),
        (
            "通用脂肪醚 HBr 热裂解制醇与溴代烷 (RDKit 推演)",
            "[CX4:1]O[CX4:2]>>[C:1]O.[C:2]Br",
            {"Br": 1.0}, {}, None, False, 353.15, 443.15, 0.048, 0.88, -22.0, False,
            {"priority": 175},
        ),
        (
            "通用芳基甲醚 BBr3 低温脱甲基第一步 (生成芳氧基二溴硼烷 / RDKit 推演)",
            "[c:1]O[CH3]>>[c:1]OB(Br)Br",
            {"BrB(Br)Br": 1.0}, {"CBr": 1.0}, None, True, 195.15, 313.15, 0.080, 0.95, -86.0, True,
            {"priority": 235},
        ),
        (
            "通用芳氧基二溴硼烷遇水水解游离酚 (BBr3 脱甲基后处理 / RDKit 推演)",
            "[c:1]OB(Br)Br>>[c:1]O",
            {"O": 3.0}, {"OB(O)O": 1.0, "Br": 2.0}, None, False, 268.15, 343.15, 0.12, 0.98, -96.0, False,
            {"priority": 240},
        ),
        (
            "通用芳基甲醚 BBr3 水解总式脱甲基制酚 (3 ArOMe + BBr3 + 3 H2O / RDKit 推演)",
            "[c:1]O[CH3]>>[c:1]O",
            {"BrB(Br)Br": 1.0, "O": 3.0}, {"CBr": 3.0, "OB(O)O": 1.0}, None, False, 253.15, 333.15, 0.075, 0.94, -145.0, True,
            {"sub_coeff": 3.0, "prod_coeff": 3.0, "priority": 230},
        ),
        (
            "通用叔醇/苄醇/烯丙醇 HCl 室温 SN1 取代制氯代烷 (RDKit 推演)",
            "[CX4;H0:1][OH1]>>[C:1]Cl",
            {"Cl": 1.0}, {"O": 1.0}, None, False, 273.15, 363.15, 0.075, 0.92, -32.0, False,
            {"priority": 180},
        ),
        (
            "通用苄醇 HCl 室温取代制苄氯 (RDKit 推演)",
            "[c:2][CX4;H2,H1:1][OH1]>>[c:2][C:1]Cl",
            {"Cl": 1.0}, {"O": 1.0}, None, False, 273.15, 363.15, 0.072, 0.92, -30.0, False,
            {"priority": 180},
        ),
        (
            "通用伯/仲醇 Lucas 试剂 (HCl/ZnCl2) 取代制氯代烷 (RDKit 推演)",
            "[CX4;H2,H1:1][OH1]>>[C:1]Cl",
            {"Cl": 1.0}, {"O": 1.0}, "ZnCl2", False, 293.15, 393.15, 0.056, 0.88, -22.0, False,
            {"priority": 175},
        ),
        (
            "通用酮酸催化 α-溴代 (Br2 / H+ / RDKit 推演)",
            "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):2](=O)[CX4;H3,H2,H1:3]>>[#6:1][C:2](=O)[C:3]Br",
            {"BrBr": 1.0}, {"Br": 1.0}, "acid:general", False, 283.15, 363.15, 0.068, 0.90, -58.0, True,
            {"priority": 195},
        ),
        (
            "通用芳烃苄位 NBS 自由基选择性溴代 (Wohl-Ziegler / RDKit 推演)",
            "[c:1][CX4;H3,H2,H1:2]>>[c:1][C:2]Br",
            {"O=C1CCC(=O)N1Br": 1.0}, {"O=C1CCC(=O)N1": 1.0}, "cat:radical", False, 313.15, 393.15, 0.068, 0.91, -64.0, False,
            {"priority": 220},
        ),
        (
            "通用烯丙位 NBS 自由基选择性溴代 (Wohl-Ziegler / RDKit 推演)",
            "[C:1]=[C:3][CX4;H3,H2,H1:2]>>[C:1]=[C:3][C:2]Br",
            {"O=C1CCC(=O)N1Br": 1.0}, {"O=C1CCC(=O)N1": 1.0}, "cat:radical", False, 313.15, 393.15, 0.066, 0.90, -60.0, False,
            {"priority": 218},
        ),
        (
            "通用 Gabriel 合成：N-烷基邻苯二甲酰亚胺肼解制伯胺 (RDKit 推演)",
            "O=C1N([CX4:1])C(=O)c2ccccc12>>[C:1]N",
            {"NN": 1.0}, {"O=c1[nH][nH]c(=O)c2ccccc12": 1.0}, None, False, 333.15, 413.15, 0.064, 0.93, -46.0, False,
            {"priority": 230},
        ),
        (
            "通用 1,3-二酮与肼缩合关环制吡唑 (Knorr 吡唑合成 / RDKit 推演)",
            "[#6:1][C:2](=O)[CH2,CH1:3][C:4](=O)[#6:5]>>[#6:1][c:2]1[c:3][c:4]([#6:5])[nH]n1",
            {"NN": 1.0}, {"O": 2.0}, None, False, 293.15, 393.15, 0.072, 0.93, -74.0, False,
            {"priority": 255},
        ),
        (
            "通用 1,3-二酮与芳肼缩合关环制 1-芳基吡唑 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2,CH1:3][C:4](=O)[#6:5].[c:6][NH1:7][NH2:8]>>[#6:1][c:2]1[c:3][c:4]([#6:5])[n:7]([c:6])[n:8]1",
            {}, {"O": 2.0}, None, False, 303.15, 403.15, 0.068, 0.92, -72.0, False,
            {"priority": 258},
        ),
        (
            "通用 1,3-二酮与羟胺缩合关环制异噁唑 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2,CH1:3][C:4](=O)[#6:5]>>[#6:1][c:2]1[c:3][c:4]([#6:5])on1",
            {"NO": 1.0}, {"O": 2.0}, None, False, 293.15, 393.15, 0.068, 0.91, -68.0, False,
            {"priority": 255},
        ),
        (
            "通用邻氨基苯甲醛与酮 Friedlander 缩合制喹啉 (RDKit 推演)",
            "[c:1]1([NH2:7])[c:2]([CH1:8]=O)[c:3][c:4][c:5][c:6]1.[#6:9][C:10](=O)[CH2,CH3:11]>>[c:1]12[n:7][c:10]([#6:9])[c:11][c:8][c:2]1[c:3][c:4][c:5][c:6]2",
            {}, {"O": 2.0}, "base:mild", False, 333.15, 423.15, 0.060, 0.90, -68.0, False,
            {"priority": 265},
        ),
        (
            "通用 α-溴代酮与硫脲 Hantzsch 缩合制 2-氨基噻唑 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2,CH1:3]Br>>[#6:1][c:2]1[c:3]sc(N)n1",
            {"NC(N)=S": 1.0}, {"O": 1.0, "Br": 1.0}, None, False, 323.15, 393.15, 0.068, 0.92, -62.0, False,
            {"priority": 260},
        ),
    ])
    # 叔胺季铵化 & Gabriel 邻苯二甲酰亚胺钾烷基化 (Br/Cl/I)
    for x_sym, x_ion, kx_salt in (("I", "[I-]", "[I-].[K+]"), ("Br", "[Br-]", "[Br-].[K+]"), ("Cl", "[Cl-]", "[Cl-].[K+]")):
        extra.append((
            f"通用叔胺与卤代烷 (R-{x_sym}) 季铵化制季铵盐 (Menschutkin / RDKit 推演)",
            f"[NX3;H0;!$(NC=O):1]([#6:2])([#6:3])[#6:4].[CX4;H3,H2:5]{x_sym}>>([N+:1]([#6:2])([#6:3])([#6:4])[C:5].{x_ion})",
            {}, {}, None, False, 283.15, 393.15, 0.068, 0.94, -56.0, False,
            {"priority": 185},
        ))
        extra.append((
            f"通用 Gabriel 合成：邻苯二甲酰亚胺钾与卤代烷 (R-{x_sym}) 烷基化 (RDKit 推演)",
            f"([O:1]=[C:2]1[N-:3][C:4](=[O:5])[c:6]2[c:7][c:8][c:9][c:10][c:11]12.[K+]).[CX4;H3,H2,H1:12]{x_sym}>>[O:1]=[C:2]1[N+0:3]([C:12])[C:4](=[O:5])[c:6]2[c:7][c:8][c:9][c:10][c:11]12",
            {}, {kx_salt: 1.0}, None, False, 323.15, 423.15, 0.065, 0.92, -52.0, False,
            {"salt_ok": True, "priority": 230},
        ))

    # ---- 8. 进阶高阶选择性合成（K2Cr2O7 氧化、格氏硼化、Schiemann 氟代、杂原子 Michael、Strecker、氯仿卤仿） ----
    extra.extend([
        (
            "通用伯醇酸性重铬酸钾 (K2Cr2O7/H2SO4) 氧化成羧酸 (RDKit 推演)",
            "[#6:1][CH2:2][OH1]>>[#6:1][C:2](=O)O",
            {"[K+].[K+].[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]": 2.0, "O=S(=O)(O)O": 8.0},
            {"O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].[Cr+3].[Cr+3]": 2.0,
             "O=S(=O)([O-])[O-].[K+].[K+]": 2.0, "O": 11.0},
            None, False, 293.15, 393.15, 0.062, 0.90, -480.0, False,
            {"sub_coeff": 3.0, "prod_coeff": 3.0, "priority": 175},
        ),
        (
            "通用仲醇酸性重铬酸钾 (K2Cr2O7/H2SO4) 氧化成酮 (RDKit 推演)",
            "[#6:1][CH1:2]([#6:3])[OH1]>>[#6:1][C:2](=O)[#6:3]",
            {"[K+].[K+].[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]": 1.0, "O=S(=O)(O)O": 4.0},
            {"O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].[Cr+3].[Cr+3]": 1.0,
             "O=S(=O)([O-])[O-].[K+].[K+]": 1.0, "O": 7.0},
            None, False, 288.15, 383.15, 0.064, 0.91, -240.0, False,
            {"sub_coeff": 3.0, "prod_coeff": 3.0, "priority": 175},
        ),
        (
            "通用醛酸性重铬酸钾 (K2Cr2O7/H2SO4) 氧化成羧酸 (RDKit 推演)",
            "[#6:1][CH1:2]=O>>[#6:1][C:2](=O)O",
            {"[K+].[K+].[O-][Cr](=O)(=O)O[Cr](=O)(=O)[O-]": 1.0, "O=S(=O)(O)O": 4.0},
            {"O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].O=S(=O)([O-])[O-].[Cr+3].[Cr+3]": 1.0,
             "O=S(=O)([O-])[O-].[K+].[K+]": 1.0, "O": 4.0},
            None, False, 288.15, 383.15, 0.066, 0.92, -255.0, False,
            {"sub_coeff": 3.0, "prod_coeff": 3.0, "priority": 178},
        ),
        (
            "通用格氏试剂与硼酸三甲酯硼化水解制芳基/烷基硼酸 (Suzuki 原料闭环 / RDKit 推演)",
            "[#6:1][Mg][Br]>>[#6:1]B(O)O",
            {"COB(OC)OC": 1.0, "O": 3.0}, {"CO": 3.0, "[Br-].[Mg+2].[OH-]": 1.0},
            None, False, 195.15, 313.15, 0.070, 0.91, -125.0, False,
            {"priority": 225},
        ),
        (
            "通用重氮盐 Balz-Schiemann 氟硼酸热解制芳基氟 (RDKit 推演)",
            "([c:1][N+]#N.[Cl-])>>[c:1]F",
            {"F[B-](F)(F)F.[H+]": 1.0}, {"N#N": 1.0, "FB(F)F": 1.0, "Cl": 1.0},
            None, False, 323.15, 433.15, 0.062, 0.88, -68.0, True,
            {"salt_ok": True, "priority": 230},
        ),
        (
            "通用 α,β-不饱和羰基/酯 aza-Michael 胺类 1,4-共轭加成 (RDKit 推演)",
            "[CH2,CH1:1]=[CH1:2][C:3](=[O:4])[#6,O:5].[NX3;H2,H1;!$(NC=O):6]>>[N:6][C:1][CH2:2][C:3](=[O:4])[#6,O:5]",
            {}, {}, None, False, 283.15, 373.15, 0.064, 0.91, -54.0, False,
            {"priority": 215},
        ),
        (
            "通用 α,β-不饱和羰基/酯 thia-Michael 硫醇 1,4-共轭加成 (RDKit 推演)",
            "[CH2,CH1:1]=[CH1:2][C:3](=[O:4])[#6,O:5].[SX2;H1:6][#6:7]>>[#6:7][S:6][C:1][CH2:2][C:3](=[O:4])[#6,O:5]",
            {}, {}, "base:mild", False, 283.15, 363.15, 0.068, 0.93, -58.0, False,
            {"priority": 220},
        ),
        (
            "通用醛 Strecker 氨-氰化氢缩合制 α-氨基腈 (氨基酸核心前体 / RDKit 推演)",
            "[#6:1][CH1:2]=O>>[#6:1][CH1:2](N)C#N",
            {"N": 1.0, "C#N": 1.0}, {"O": 1.0}, None, False, 273.15, 343.15, 0.066, 0.91, -52.0, False,
            {"priority": 210},
        ),
        (
            "通用甲基酮次氯酸钠 (NaClO) 氯仿卤仿氧化制羧酸钠 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH3]>>([#6:1][C:2](=O)[O-].[Na+])",
            {"[Na+].[O-]Cl": 3.0}, {"ClC(Cl)Cl": 1.0, "[Na+].[OH-]": 2.0}, None, False, 283.15, 363.15, 0.068, 0.92, -160.0, False,
            {"priority": 185},
        ),
        # ---- 9. 补齐 7 类核心通用机理：Gilman 铜锂、Na/NH3 反式还原、氧化性臭氧化、一锅 Robinson 增环 ----
        (
            "通用 Gilman 铜锂 1,4-共轭加成制烯醇锂 (R2CuLi + α,β-不饱和羰基 / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[CH2,CH1:3]=[CH1,CH0:4][C:5](=[O:6])>>([#6:1][C:3][C:4]=[C:5][O-:6].[Li+]).[#6:2][Cu]",
            {}, {}, None, True, 195.15, 298.15, 0.082, 0.94, -102.0, False,
            {"salt_ok": True, "priority": 285},
        ),
        (
            "通用 Gilman 铜锂酰氯高选择性制酮 (R2CuLi + R'-COCl / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[#6:3][C:4](=[O:5])Cl>>[#6:3][C:4](=[O:5])[#6:1].[#6:2][Cu]",
            {}, {"[Cl-].[Li+]": 1.0}, None, True, 195.15, 288.15, 0.086, 0.94, -118.0, False,
            {"salt_ok": True, "priority": 320},
        ),
        (
            "通用 Gilman 铜锂 Corey-House 偶联 (R2CuLi + R'-Br / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[CX4;H3,H2,H1:3]Br>>[#6:1][C:3].[#6:2][Cu]",
            {}, {"[Br-].[Li+]": 1.0}, None, True, 223.15, 323.15, 0.072, 0.91, -110.0, False,
            {"salt_ok": True, "priority": 240},
        ),
        (
            "通用 Gilman 铜锂 Corey-House 偶联 (R2CuLi + R'-I / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[CX4;H3,H2,H1:3]I>>[#6:1][C:3].[#6:2][Cu]",
            {}, {"[I-].[Li+]": 1.0}, None, True, 223.15, 323.15, 0.076, 0.92, -112.0, False,
            {"salt_ok": True, "priority": 240},
        ),
        (
            "通用 Gilman 铜锂 Corey-House 偶联 (R2CuLi + R'-Cl / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[CX4;H3,H2,H1:3]Cl>>[#6:1][C:3].[#6:2][Cu]",
            {}, {"[Cl-].[Li+]": 1.0}, None, True, 233.15, 333.15, 0.066, 0.89, -106.0, False,
            {"salt_ok": True, "priority": 235},
        ),
        (
            "通用 Gilman 铜锂芳卤交叉偶联 (R2CuLi + Ar-Br / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[c:3]Br>>[#6:1][c:3].[#6:2][Cu]",
            {}, {"[Br-].[Li+]": 1.0}, None, True, 253.15, 353.15, 0.068, 0.89, -104.0, False,
            {"salt_ok": True, "priority": 235},
        ),
        (
            "通用 Gilman 铜锂芳卤交叉偶联 (R2CuLi + Ar-I / RDKit 推演)",
            "([#6:1][Cu-][#6:2].[Li+]).[c:3]I>>[#6:1][c:3].[#6:2][Cu]",
            {}, {"[I-].[Li+]": 1.0}, None, True, 253.15, 353.15, 0.072, 0.91, -108.0, False,
            {"salt_ok": True, "priority": 235},
        ),
        (
            "通用内炔 Na/NH3(l) 溶解金属反式半还原制 (E)-烯烃 (RDKit 推演)",
            "[#6:1][C:2]#[C:3][#6:4]>>[#6:1]/[CH1:2]=[CH1:3]/[#6:4]",
            {"[Na]": 2.0, "N": 2.0}, {"[NH2-].[Na+]": 2.0}, None, True, 195.15, 258.15, 0.074, 0.93, -142.0, False,
            {"priority": 235},
        ),
        (
            "通用端烯氧化性臭氧化制羧酸与 CO2 (O3/H2O2 / RDKit 推演)",
            "[#6:1][CH1,CH0:2]=[CH2]>>[#6:1][C:2](=O)O",
            {"O=[O+][O-]": 1.0, "OO": 2.0}, {"O=C=O": 1.0, "O": 3.0}, None, False, 195.15, 323.15, 0.070, 0.91, -285.0, True,
            {"priority": 220},
        ),
        (
            "通用开链内烯氧化性臭氧化断裂制双羧酸 (O3/H2O2 / RDKit 推演)",
            "[#6:1][CH1;!R:2]=[CH1;!R:3][#6:4]>>[#6:1][C:2](=O)O.[#6:4][C:3](=O)O",
            {"O=[O+][O-]": 1.0, "OO": 1.0}, {"O": 1.0}, None, False, 195.15, 323.15, 0.070, 0.91, -265.0, False,
            {"priority": 218},
        ),
        (
            "通用环烯氧化性臭氧化断裂制二元羧酸 (O3/H2O2 / RDKit 推演)",
            "([CH1;R:1]=[CH1;R:2])>>([C:1](=O)O.[C:2](=O)O)",
            {"O=[O+][O-]": 1.0, "OO": 1.0}, {"O": 1.0}, None, False, 195.15, 323.15, 0.072, 0.92, -268.0, False,
            {"priority": 222},
        ),
        (
            "通用环酮与甲基乙烯基酮一锅 Robinson 增环制稠环烯酮 (RDKit 推演)",
            "[CX4;H2,H1;R:1][C;R:2](=[O:3])[CX4;R:4].[CH2:5]=[CH1:6][C:7](=[O:8])[CH3:9]>>[C:1]1[C:2](=[CH1:9][C:7](=[O:8])[CH2:6][CH2:5]1)[C:4]",
            {}, {"O": 1.0}, "base:strong", False, 313.15, 393.15, 0.056, 0.87, -58.0, False,
            {"priority": 245},
        ),
    ])

    return extra


def _build_retro_powerup_templates():
    """补充高频经典有机合成正向模板（均经 RDKit AddHs + 形式电荷逐原子严格配平校验）：
    四唑、1H-1,2,3-三唑、咪唑、巴比妥酸/苯巴比妥、蒽醌脱氧制蒽、脱氢芳构化、
    Mallory 光化学制菲、Ullmann 二芳醚、Fries 重排、黄酮氧化关环、9-芴酮/芴、
    HVZ α-氯代、芳环氯磺化、糖精氧化关环、Ruzicka 环戊酮、Freund 环丁烷、
    Reppe 环辛四烯、Schleyer 金刚烷、1,4-立方烷二甲酸脱羧、酯水解与芳羧酸脱羧等。
    """
    return [
        (
            "Demko-Sharpless 腈与叠氮钠 [3+2] 环加成制 5-取代-1H-四唑 (RDKit 推演)",
            "[#6:1][C:2]#[N:3]>>[#6:1][c:2]1nn[nH][n]1",
            {"[N-]=[N+]=[N-].[Na+]": 1.0, "[Cl-].[NH4+]": 1.0}, {"[Cl-].[Na+]": 1.0, "N": 1.0},
            None, False, 353.15, 433.15, 0.055, 0.86, -92.0, True,
            {"priority": 265},
        ),
        (
            "HCN 与叠氮钠 [3+2] 环加成制 1H-四唑 (RDKit 推演)",
            "[CH1:1]#[N:2]>>[cH1:1]1nn[nH][n]1",
            {"[N-]=[N+]=[N-].[Na+]": 1.0, "[Cl-].[NH4+]": 1.0}, {"[Cl-].[Na+]": 1.0, "N": 1.0},
            None, False, 353.15, 433.15, 0.055, 0.85, -88.0, True,
            {"priority": 268},
        ),
        (
            "Huisgen 端炔与叠氮钠 [3+2] 环加成制 1H-1,2,3-三唑 (RDKit 推演)",
            "[#6:1][C:2]#[CH1:3]>>[#6:1][c:2]1[cH1:3]n[nH]n1",
            {"[N-]=[N+]=[N-].[Na+]": 1.0, "[Cl-].[NH4+]": 1.0}, {"[Cl-].[Na+]": 1.0, "N": 1.0},
            None, False, 353.15, 433.15, 0.052, 0.84, -108.0, True,
            {"priority": 260},
        ),
        (
            "乙炔与叠氮钠 [3+2] 环加成制 1H-1,2,3-三唑 (RDKit 推演)",
            "[CH1:1]#[CH1:2]>>[cH1:1]1[cH1:2]n[nH]n1",
            {"[N-]=[N+]=[N-].[Na+]": 1.0, "[Cl-].[NH4+]": 1.0}, {"[Cl-].[Na+]": 1.0, "N": 1.0},
            None, False, 343.15, 423.15, 0.052, 0.82, -112.0, True,
            {"priority": 262},
        ),
        (
            "Debus-Radziszewski 乙二醛+甲醛+氨合成咪唑 (RDKit 推演)",
            "[CH1:1](=O)[CH1:2]=O.[CH2:3]=O>>[cH1:1]1[cH1:2][nH][cH1:3]n1",
            {"N": 2.0}, {"O": 3.0},
            None, False, 323.15, 393.15, 0.050, 0.78, -96.0, False,
            {"priority": 255},
        ),
        (
            "Debus-Radziszewski 乙二醛+醛+氨合成 2-取代咪唑 (RDKit 推演)",
            "[CH1:1](=O)[CH1:2]=O.[#6:4][CH1:3]=O>>[cH1:1]1[cH1:2][nH][c:3]([#6:4])n1",
            {"N": 2.0}, {"O": 3.0},
            None, False, 323.15, 393.15, 0.050, 0.76, -96.0, False,
            {"priority": 252},
        ),
        (
            "丙二酸二乙酯与尿素缩合制巴比妥类/巴比妥酸 (RDKit 推演)",
            "CCOC(=O)[C:1]C(=O)OCC.[NH2:2]C(=O)[NH2:3]>>O=C1[C:1]C(=O)[NH:3]C(=O)[NH:2]1",
            {}, {"CCO": 2.0},
            None, False, 333.15, 413.15, 0.052, 0.84, -46.0, False,
            {"priority": 260},
        ),
        (
            "9,10-蒽醌 Zn/HCl 还原脱氧制蒽 (RDKit 推演)",
            "O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2C(=O)[c:7]2[c:8][c:9][c:10][c:11][c:12]21>>[cH1]1[c:1]2[c:2][c:3][c:4][c:5][c:6]2[cH1][c:7]2[c:8][c:9][c:10][c:11][c:12]21",
            {"[Zn]": 3.0, "Cl": 6.0}, {"Cl[Zn]Cl": 3.0, "O": 2.0},
            None, False, 343.15, 433.15, 0.054, 0.85, -165.0, False,
            {"priority": 270},
        ),
        (
            "9,10-二氢蒽 Pd/C 高温脱氢芳构化制蒽 (RDKit 推演)",
            "[c:1]12[CH2;R][c:3]3[c:4][c:5][c:6][c:7][c:8]3[CH2;R][c:2]1[c:9][c:10][c:11][c:12]2>>[c:1]12[cH1][c:3]3[c:4][c:5][c:6][c:7][c:8]3[cH1][c:2]1[c:9][c:10][c:11][c:12]2",
            {}, {"[H][H]": 1.0},
            "Pd/C", False, 423.15, 573.15, 0.048, 0.86, 48.0, True,
            {"priority": 250},
        ),
        (
            "9,10-二氢菲 Pd/C 高温脱氢芳构化制菲 (RDKit 推演)",
            "[c:1]1([CH2;R][CH2;R][c:8]2[c:9][c:10][c:11][c:12][c:13]2)[c:2][c:3][c:4][c:5][c:6]1>>[c:1]12[cH1][cH1][c:8]3[c:9][c:10][c:11][c:12][c:13]3-[c:2]1[c:3][c:4][c:5][c:6]2",
            {}, {"[H][H]": 1.0},
            "Pd/C", False, 423.15, 573.15, 0.048, 0.86, 45.0, True,
            {"priority": 250},
        ),
        (
            "1,2,3,4-四氢咔唑 Pd/C 脱氢芳构化制咔唑 (RDKit 推演)",
            "[c:1]12[c:2][c:3][c:4][c:5][c:6]1[nH:7][c:8]1[c:9]2[CH2;R][CH2;R][CH2;R][CH2;R]1>>[c:1]12[c:2][c:3][c:4][c:5][c:6]1[nH:7][c:8]1[c:9]2[cH1][cH1][cH1][cH1]1",
            {}, {"[H][H]": 2.0},
            "Pd/C", False, 423.15, 573.15, 0.048, 0.84, 72.0, True,
            {"priority": 260},
        ),
        (
            "四氢萘 Pd/C 高温脱氢芳构化制萘 (RDKit 推演)",
            "[c:1]12[c:2][c:3][c:4][c:5][c:6]1[CH2;R][CH2;R][CH2;R][CH2;R]2>>[c:1]12[c:2][c:3][c:4][c:5][c:6]1[cH1][cH1][cH1][cH1]2",
            {}, {"[H][H]": 2.0},
            "Pd/C", False, 423.15, 573.15, 0.048, 0.84, 80.0, True,
            {"priority": 248},
        ),
        (
            "1,4-二氢吡啶脱氢芳构化制吡啶 (RDKit 推演)",
            "[#6;R:1]1=[#6;R:2][NH1;R:3][#6;R:4]=[#6;R:5][CH2;R:6]1>>[c:1]1[c:2][n:3][c:4][c:5][cH1:6]1",
            {}, {"[H][H]": 1.0},
            "Pd/C", False, 353.15, 513.15, 0.056, 0.88, -32.0, True,
            {"priority": 245},
        ),
        (
            "Mallory 二苯乙烯 I2 光化学氧化关环制菲 (RDKit 推演)",
            "[CH1:1]([c:2]1[cH1:3][c:4][c:5][c:6][c:7]1)=[CH1:8][c:9]1[cH1:10][c:11][c:12][c:13][c:14]1>>[cH1:1]1[cH1:8][c:9]2[c:10]([c:11][c:12][c:13][c:14]2)-[c:3]2[c:2]1[c:7][c:6][c:5][c:4]2",
            {"II": 1.0}, {"I": 2.0},
            "hv", False, 283.15, 353.15, 0.052, 0.85, -42.0, True,
            {"priority": 265},
        ),
        (
            "Ullmann 芳溴与酚碱催化偶联制二芳醚 (RDKit 推演)",
            "[c:1]Br.[c:2][OH1]>>[c:1]O[c:2]",
            {"[Na+].[OH-]": 1.0}, {"[Br-].[Na+]": 1.0, "O": 1.0},
            None, False, 383.15, 473.15, 0.048, 0.82, -48.0, False,
            {"priority": 240},
        ),
        (
            "Fries 酚酯 AlCl3 重排制邻羟基芳酮 (RDKit 推演)",
            "[c:1]([O:2][C:3](=O)[#6:4])[cH1:5]>>[c:1]([OH1:2])[c:5][C:3](=O)[#6:4]",
            {}, {},
            "AlCl3", True, 353.15, 443.15, 0.052, 0.78, -28.0, False,
            {"priority": 248},
        ),
        (
            "2'-羟基查尔酮 I2 氧化关环制黄酮 (RDKit 推演)",
            "[c:1]1[c:2][c:3][c:4][c:5]([OH1:7])[c:6]1[C:8](=O)[CH1:9]=[CH1:10][#6:11]>>[c:1]1[c:2][c:3][c:4][c:5]2[o:7][c:10]([#6:11])=[cH1:9][c:8](=O)[c:6]21",
            {"II": 1.0}, {"I": 2.0},
            None, False, 373.15, 443.15, 0.052, 0.86, -54.0, True,
            {"priority": 266},
        ),
        (
            "邻苯基苯甲酰氯分子内 Friedel-Crafts 酰基化制 9-芴酮 (RDKit 推演)",
            "O=C(Cl)[c:1]1[c:2][c:3][c:4][c:5][c:6]1-[c:7]1[cH1:8][c:9][c:10][c:11][c:12]1>>O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2",
            {}, {"Cl": 1.0},
            "AlCl3", True, 313.15, 393.15, 0.064, 0.90, -52.0, True,
            {"priority": 268},
        ),
        (
            "邻苯基苯甲酸酸催化分子内闭环制 9-芴酮 (RDKit 推演)",
            "O=C(O)[c:1]1[c:2][c:3][c:4][c:5][c:6]1-[c:7]1[cH1:8][c:9][c:10][c:11][c:12]1>>O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2",
            {}, {"O": 1.0},
            "O=S(=O)(O)O", False, 353.15, 433.15, 0.056, 0.86, -24.0, False,
            {"priority": 262},
        ),
        (
            "9-芴酮 Wolff-Kishner 脱氧还原制芴 (RDKit 推演)",
            "O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2>>[CH2]1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2",
            {"NN": 1.0}, {"N#N": 1.0, "O": 1.0},
            "[K+].[OH-]", False, 403.15, 483.15, 0.054, 0.86, -120.0, True,
            {"priority": 264},
        ),
        (
            "乙酸/羧酸 HVZ α-氯代 (Cl2 / RDKit 推演)",
            "[CH3:1][C:2](=O)[OH1:3]>>Cl[CH2:1][C:2](=O)[OH1:3]",
            {"ClCl": 1.0}, {"Cl": 1.0},
            None, False, 333.15, 393.15, 0.058, 0.86, -86.0, True,
            {"priority": 244},
        ),
        (
            "通用羧酸 HVZ α-氯代 (CH2 / RDKit 推演)",
            "[#6:1][CH2:2][C:3](=O)[OH1:4]>>[#6:1][CH1:2](Cl)[C:3](=O)[OH1:4]",
            {"ClCl": 1.0}, {"Cl": 1.0},
            None, False, 333.15, 393.15, 0.056, 0.84, -84.0, True,
            {"priority": 242},
        ),
        (
            "芳环氯磺化 (H2SO4+SOCl2 一锅制芳磺酰氯 / RDKit 推演)",
            "[cH1:1]>>[c:1]S(=O)(=O)Cl",
            {"O=S(=O)(O)O": 1.0, "O=S(Cl)Cl": 2.0}, {"O=S=O": 2.0, "Cl": 3.0},
            None, False, 303.15, 373.15, 0.050, 0.80, -95.0, True,
            {"priority": 246},
        ),
        (
            "邻甲苯磺酰胺 KMnO4 氧化关环制糖精 (RDKit 推演)",
            "[c:1]1([CH3])[c:2](S(=O)(=O)[NH2:3])[c:4][c:5][c:6][c:7]1>>O=C1[NH1:3]S(=O)(=O)[c:2]2[c:4][c:5][c:6][c:7][c:1]12",
            {"[K+].[O]=[Mn](=[O])(=[O])[O-]": 2.0}, {"O=[Mn]=O": 2.0, "[K+].[OH-]": 2.0, "O": 1.0},
            None, False, 333.15, 393.15, 0.050, 0.80, -320.0, False,
            {"priority": 268},
        ),
        (
            "Ruzicka 己二酸脱羧关环制环戊酮 (RDKit 推演)",
            "O=C(O)[CH2:1][CH2:2][CH2:3][CH2:4]C(=O)O>>O=C1[CH2:1][CH2:2][CH2:3][CH2:4]1",
            {}, {"O=C=O": 1.0, "O": 1.0},
            None, False, 523.15, 623.15, 0.044, 0.78, 32.0, True,
            {"priority": 260},
        ),
        (
            "Freund 1,4-二溴丁烷 Zn 关环制环丁烷 (RDKit 推演)",
            "Br[CH2:1][CH2:2][CH2:3][CH2:4]Br>>[CH2:1]1[CH2:2][CH2:3][CH2:4]1",
            {"[Zn]": 1.0}, {"[Br][Zn][Br]": 1.0},
            None, False, 353.15, 433.15, 0.048, 0.74, -85.0, True,
            {"priority": 262},
        ),
        (
            "Reppe 乙炔 Ni 催化四聚制环辛四烯 (RDKit 推演)",
            "C#C>>C1=CC=CC=CC=C1",
            {"C#C": 3.0}, {},
            None, False, 333.15, 403.15, 0.045, 0.70, -490.0, False,
            {"priority": 260},
        ),
        (
            "双环戊二烯 Pd/C 催化加氢制四氢双环戊二烯 (RDKit 推演)",
            "C1=CC2C3C=CC(C3)C2C1>>C1CC2C3CCC(C3)C2C1",
            {"[H][H]": 2.0}, {},
            "Pd/C", False, 293.15, 393.15, 0.068, 0.94, -245.0, False,
            {"priority": 262},
        ),
        (
            "Schleyer 四氢双环戊二烯 AlCl3 重排制金刚烷 (RDKit 推演)",
            "C1CC2C3CCC(C3)C2C1>>C1C2CC3CC1CC(C2)C3",
            {}, {},
            "AlCl3", True, 413.15, 493.15, 0.044, 0.65, -38.0, False,
            {"priority": 266},
        ),
        (
            "1,4-立方烷二甲酸脱羧制立方烷 (RDKit 推演)",
            "O=C(O)C12C3C4C5C3C1C5(C(=O)O)C42>>C12C3C4C1C5C2C3C45",
            {}, {"O=C=O": 2.0},
            None, False, 403.15, 493.15, 0.046, 0.72, 22.0, True,
            {"priority": 270},
        ),
        (
            "通用羧酸酯酸催化水解制羧酸与醇 (RDKit 推演)",
            "[#6:1][C:2](=O)[O:3][CX4:4]>>[#6:1][C:2](=O)O.[O:3][CX4:4]",
            {"O": 1.0}, {},
            "O=S(=O)(O)O", False, 343.15, 393.15, 0.058, 0.85, -8.0, False,
            {"priority": 195},
        ),
        (
            "芳酮 Clemmensen 脱氧还原制二芳甲烷 (RDKit 推演)",
            "[c:1][C](=O)[c:2]>>[c:1][CH2][c:2]",
            {"[Zn]": 2.0, "Cl": 4.0}, {"Cl[Zn]Cl": 2.0, "O": 1.0},
            None, False, 343.15, 403.15, 0.056, 0.84, -135.0, False,
            {"priority": 232},
        ),
        (
            "芳羧酸高温脱羧 (RDKit 推演)",
            "[c:1]C(=O)O>>[cH1:1]",
            {}, {"O=C=O": 1.0},
            None, False, 453.15, 573.15, 0.040, 0.78, 12.0, True,
            {"priority": 180},
        ),
    ]


def _build_anhydride_and_diacid_templates():
    """羧酸酐合理制备（酰卤缩合 / 高级酸与乙酸酐酸酐交换）与二元酸热化学（Blanc 环酐/环酮 + 草酸脱羧）。
    彻底替代不合理的 P4O10 直接脱水制羧酸酐路线。
    """
    return [
        # ---- 低级/常规羧酸 + 酰氯/酰溴无水缩合制酸酐 ----
        (
            "通用羧酸与酰氯无水缩合制羧酸酐 (RCOOH + R'COCl / RDKit 推演)",
            "[#6:1][C:2](=[O:3])[OH1:4].[#6:5][C:6](=[O:7])Cl>>[#6:1][C:2](=[O:3])[O:4][C:6](=[O:7])[#6:5]",
            {}, {"Cl": 1.0}, None, True, 303.15, 398.15, 0.072, 0.91, -48.0, True,
            {"priority": 252},
        ),
        (
            "通用羧酸与酰溴无水缩合制羧酸酐 (RCOOH + R'COBr / RDKit 推演)",
            "[#6:1][C:2](=[O:3])[OH1:4].[#6:5][C:6](=[O:7])Br>>[#6:1][C:2](=[O:3])[O:4][C:6](=[O:7])[#6:5]",
            {}, {"Br": 1.0}, None, True, 303.15, 398.15, 0.072, 0.90, -46.0, True,
            {"priority": 250},
        ),
        # ---- 高级羧酸/芳族羧酸 + 低级酸酐 (乙酸酐) 酸酐交换法制对称酸酐 ----
        (
            "通用芳族羧酸与乙酸酐酸酐交换制芳族酸酐 (2 ArCOOH + Ac2O / RDKit 推演)",
            "[c:1][C:2](=[O:3])[OH1].[c:4][C:5](=[O:6])[OH1]>>[c:1][C:2](=[O:3])O[C:5](=[O:6])[c:4]",
            {"CC(=O)OC(C)=O": 1.0}, {"CC(=O)O": 2.0}, None, True, 373.15, 463.15, 0.056, 0.88, -12.0, False,
            {"allow_self": True, "same_reactant_only": True, "priority": 248},
        ),
        (
            "通用高级羧酸与乙酸酐酸酐交换制高级对称酸酐 (2 RCOOH + Ac2O / RDKit 推演)",
            "[#6;$([CX4][#6;!$(C(=O)O)][#6;!$(C(=O)O)]),$([CX4]([#6;!$(C(=O)O)])[#6;!$(C(=O)O)]),$([C;R]):1][C:2](=[O:3])[OH1].[#6;$([CX4][#6;!$(C(=O)O)][#6;!$(C(=O)O)]),$([CX4]([#6;!$(C(=O)O)])[#6;!$(C(=O)O)]),$([C;R]):4][C:5](=[O:6])[OH1]>>[#6:1][C:2](=[O:3])O[C:5](=[O:6])[#6:4]",
            {"CC(=O)OC(C)=O": 1.0}, {"CC(=O)O": 2.0}, None, True, 373.15, 463.15, 0.054, 0.87, -10.0, False,
            {"allow_self": True, "same_reactant_only": True, "priority": 246},
        ),
        # ---- 二元酸热化学（草酸/丙二酸脱羧，1,4-/1,5-/邻位/顺式自脱水成酐，1,6-/1,7-Blanc 脱羧成环酮） ----
        (
            "草酸 (乙二酸) 加热热脱羧制甲酸 (RDKit 推演)",
            "O=C(O)C(=O)O>>O=CO",
            {}, {"O=C=O": 1.0}, None, False, 423.15, 513.15, 0.058, 0.85, 16.0, True,
            {"priority": 268},
        ),
        (
            "1,4-二元酸 (丁二酸类) 加热自脱水成五元环酸酐 (Blanc / RDKit 推演)",
            "[CX3:1](=[O:2])([OH1])[CX4:3][CX4:4][CX3:5](=[O:6])[OH1:7]>>[C:1]1(=[O:2])[C:3][C:4][C:5](=[O:6])[O:7]1",
            {}, {"O": 1.0}, None, False, 423.15, 533.15, 0.062, 0.92, 18.0, False,
            {"priority": 270},
        ),
        (
            "1,5-二元酸 (戊二酸类) 加热自脱水成六元环酸酐 (Blanc / RDKit 推演)",
            "[CX3:1](=[O:2])([OH1])[CX4:3][CX4:4][CX4:8][CX3:5](=[O:6])[OH1:7]>>[C:1]1(=[O:2])[C:3][C:4][C:8][C:5](=[O:6])[O:7]1",
            {}, {"O": 1.0}, None, False, 423.15, 533.15, 0.060, 0.90, 20.0, False,
            {"priority": 270},
        ),
        (
            "邻苯二甲酸类加热自脱水成苯酐 (RDKit 推演)",
            "[c:3]1([CX3:1](=[O:2])[OH1])[c:4]([CX3:5](=[O:6])[OH1:7])[c:8][c:9][c:10][c:11]1>>[c:3]12[c:4]([c:8][c:9][c:10][c:11]1)[C:5](=[O:6])[O:7][C:1]2(=[O:2])",
            {}, {"O": 1.0}, None, False, 433.15, 543.15, 0.064, 0.93, 14.0, False,
            {"priority": 272},
        ),
        (
            "顺丁烯二酸 (顺式烯二酸) 加热自脱水成马来酸酐 (RDKit 推演)",
            "[CX3:1](=[O:2])([OH1])[CX3:3]=[CX3:4][CX3:5](=[O:6])[OH1:7]>>[C:1]1(=[O:2])[C:3]=[C:4][C:5](=[O:6])[O:7]1",
            {}, {"O": 1.0}, None, False, 413.15, 513.15, 0.062, 0.91, 16.0, False,
            {"cis_diacid_only": True, "priority": 270},
        ),
        (
            "1,6-二元酸 (己二酸类) 高温热脱羧关环制环戊酮 (Blanc-Ruzicka / RDKit 推演)",
            "O=C(O)[CX4:1][CX4:2][CX4:3][CX4:4]C(=O)O>>O=C1[C:1][C:2][C:3][C:4]1",
            {}, {"O=C=O": 1.0, "O": 1.0}, None, False, 513.15, 623.15, 0.046, 0.78, 32.0, True,
            {"priority": 264},
        ),
        (
            "1,7-二元酸 (庚二酸类) 高温热脱羧关环制环己酮 (Blanc-Ruzicka / RDKit 推演)",
            "O=C(O)[CX4:1][CX4:2][CX4:3][CX4:4][CX4:5]C(=O)O>>O=C1[C:1][C:2][C:3][C:4][C:5]1",
            {}, {"O=C=O": 1.0, "O": 1.0}, None, False, 513.15, 623.15, 0.046, 0.78, 30.0, True,
            {"priority": 264},
        ),
    ]


def _build_rearrangement_and_cyclization_templates():
    """扩充经典重排机理与成环方式正向模板（均经 RDKit AddHs + 形式电荷逐原子严格配平校验）。"""
    return [
        # ---- 重排机理 ----
        (
            "通用环酮 Schmidt 叠氮扩环重排制内酰胺 (RDKit 推演)",
            "[#6;R:1](=[O:4])[CX4;R:2][#6:3]>>[#6:1](=[O:4])[NH1][C:2][#6:3]",
            {"[N-]=[N+]=[N-].[Na+]": 1.0, "Cl": 1.0}, {"N#N": 1.0, "[Cl-].[Na+]": 1.0},
            "acid:general", False, 293.15, 363.15, 0.056, 0.86, -155.0, True,
            {"priority": 250},
        ),
        (
            "通用 Tiffeneau-Demjanov 氨基醇扩环重排制环酮 (RDKit 推演)",
            "[CX4;R:1]([OH1])([CH2][NH2])[CX4;R:2]>>[C:1](=O)[CH2][C:2]",
            {"O=N[O-].[Na+]": 1.0, "Cl": 1.0}, {"N#N": 1.0, "O": 2.0, "[Cl-].[Na+]": 1.0},
            None, False, 273.15, 323.15, 0.058, 0.80, -148.0, True,
            {"priority": 258},
        ),
        (
            "通用二烯酮-酚重排 (Dienone-Phenol / RDKit 推演)",
            "O=C1[CH1:2]=[CH1:3][C:4]([#6:7])([#6:8])[CH1:5]=[CH1:6]1>>Oc1[c:2][c:3]([#6:7])[c:4]([#6:8])[c:5][c:6]1",
            {}, {}, "acid:general", False, 298.15, 383.15, 0.056, 0.88, -92.0, False,
            {"priority": 256},
        ),
        (
            "通用 1,2-二芳肼联苯胺酸催化重排 (Benzidine / RDKit 推演)",
            "[c:1]1([NH1][NH1][c:7]2[cH1:8][cH1:9][cH1:10][cH1:11][cH1:12]2)[cH1:2][cH1:3][cH1:4][cH1:5][cH1:6]1>>[NH2][c:4]1[c:3][c:2][c:1]([c:7]2[c:8][c:9][c:10](N)[c:11][c:12]2)[c:6][c:5]1",
            {}, {}, "acid:general", False, 293.15, 373.15, 0.058, 0.82, -74.0, False,
            {"priority": 260},
        ),
        (
            "通用偶氮苯 Zn/HCl 还原制 1,2-二芳肼 (RDKit 推演)",
            "[c:1][N:2]=[N:3][c:4]>>[c:1][NH1:2][NH1:3][c:4]",
            {"[Zn]": 1.0, "Cl": 2.0}, {"Cl[Zn]Cl": 1.0},
            None, False, 303.15, 373.15, 0.060, 0.88, -142.0, False,
            {"priority": 248},
        ),
        (
            "通用硝基芳烃还原偶联制偶氮苯 (RDKit 推演)",
            "[c:1][N+](=O)[O-].[c:2][N+](=O)[O-]>>[c:1]N=N[c:2]",
            {"[H][H]": 4.0}, {"O": 4.0},
            "base:strong", False, 333.15, 423.15, 0.048, 0.80, -320.0, False,
            {"allow_self": True, "same_reactant_only": True, "priority": 242},
        ),
        (
            "通用酰氯与重氮甲烷制 α-重氮酮 (Arndt-Eistert Step 1 / RDKit 推演)",
            "[#6:1][C:2](=O)Cl>>[#6:1][C:2](=O)[CH1]=[N+]=[N-]",
            {"C=[N+]=[N-]": 1.0}, {"Cl": 1.0},
            None, True, 268.15, 308.15, 0.068, 0.88, -68.0, True,
            {"priority": 258},
        ),
        (
            "通用 α-重氮酮 Wolff 重排水解增碳制羧酸 (Arndt-Eistert Step 2 / RDKit 推演)",
            "[#6:1][C:2](=O)[CH1:3]=[N+]=[N-]>>[#6:1][CH2:3][C:2](=O)O",
            {"O": 1.0}, {"N#N": 1.0},
            None, False, 298.15, 373.15, 0.062, 0.86, -182.0, True,
            {"priority": 260},
        ),
        (
            "通用 α-重氮酮 Wolff 重排醇解增碳制酯 (Arndt-Eistert Step 2 / RDKit 推演)",
            "[#6:1][C:2](=O)[CH1:3]=[N+]=[N-].[O;H1;!$(OC=O):4][#6:5]>>[#6:1][CH2:3][C:2](=O)[O:4][#6:5]",
            {}, {"N#N": 1.0},
            None, False, 298.15, 373.15, 0.062, 0.86, -176.0, True,
            {"priority": 258},
        ),
        (
            "通用酮酸催化 α-氯代 (Cl2 / H+ / RDKit 推演)",
            "[#6:1][C;!$(C(O)=O);!$(C(=O)N);!$(C(=O)O[#6]):2](=O)[CX4;H2,H3:3]>>[#6:1][C:2](=O)[C:3]Cl",
            {"ClCl": 1.0}, {"Cl": 1.0},
            "acid:general", False, 283.15, 353.15, 0.056, 0.84, -84.0, True,
            {"priority": 218},
        ),
        (
            "通用芳醛安息香缩合制苯偶姻 (Benzoin / RDKit 推演)",
            "[c:1][CH1:2]=O.[c:3][CH1:4]=O>>[c:1][C:2](=O)[CH1:4](O)[c:3]",
            {}, {},
            "[C-]#N.[Na+]", False, 323.15, 383.15, 0.054, 0.84, -38.0, False,
            {"allow_self": True, "priority": 244},
        ),
        (
            "通用苯偶姻氧化制苯偶酰 (1,2-二芳酮 / RDKit 推演)",
            "[c:1][C:2](=O)[CH1:3](O)[c:4]>>[c:1][C:2](=O)[C:3](=O)[c:4]",
            {"O=O": 0.5}, {"O": 1.0},
            None, False, 323.15, 403.15, 0.056, 0.88, -118.0, False,
            {"priority": 248},
        ),
        (
            "通用苯肼与酮酸催化一锅 Fischer 吲哚环化 (RDKit 推演)",
            "[c:1]1([NH1:7][NH2:8])[cH1:2][c:3][c:4][c:5][c:6]1.[#6:9][C:10](=O)[CX4;H2,H1:11]>>[c:1]12[nH:7][c:10]([#6:9])[c:11][c:2]1[c:3][c:4][c:5][c:6]2",
            {}, {"N": 1.0, "O": 1.0},
            "acid:general", False, 343.15, 443.15, 0.056, 0.84, -92.0, False,
            {"priority": 246},
        ),
        # ---- 成环方式与 Haworth / 蒽醌长线关键步 ----
        (
            "通用芳环与丁二酸酐 Friedel-Crafts 酰基化 (Haworth Step 1 / RDKit 推演)",
            "[cH1:1].O=C1CCC(=O)O1>>[c:1]C(=O)CCC(=O)O",
            {}, {},
            "AlCl3", True, 293.15, 373.15, 0.060, 0.88, -58.0, False,
            {"priority": 258},
        ),
        (
            "通用芳环与邻苯二甲酸酐 Friedel-Crafts 酰基化 (蒽醌 Step 1 / RDKit 推演)",
            "[cH1:1].O=C1OC(=O)c2ccccc12>>[c:1]C(=O)c2ccccc2C(=O)O",
            {}, {},
            "AlCl3", True, 303.15, 383.15, 0.060, 0.88, -56.0, False,
            {"priority": 258},
        ),
        (
            "通用 2-苯甲酰基苯甲酸酸催化脱水闭环制 9,10-蒽醌 (RDKit 推演)",
            "[c:1]1([C:7](=O)O)[c:2]([C:8](=O)[c:9]2[cH1:10][c:11][c:12][c:13][c:14]2)[c:3][c:4][c:5][c:6]1>>O=C1[c:1]2[c:2]([c:3][c:4][c:5][c:6]2)[C:8](=O)[c:9]2[c:10]1[c:11][c:12][c:13][c:14]2",
            {}, {"O": 1.0},
            "O=S(=O)(O)O", False, 373.15, 463.15, 0.056, 0.86, -24.0, False,
            {"priority": 266},
        ),
        (
            "通用 1,4-二酮 Paal-Knorr 酸催化脱水制呋喃 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6]>>[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[o]1",
            {}, {"O": 1.0},
            "acid:general", False, 323.15, 413.15, 0.058, 0.86, -42.0, False,
            {"priority": 252},
        ),
        (
            "通用 1,4-二酮与 H2S Paal-Knorr 硫化环化制噻吩 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6]>>[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[s]1",
            {"S": 1.0}, {"O": 2.0},
            "acid:general", False, 333.15, 433.15, 0.056, 0.84, -56.0, False,
            {"priority": 254},
        ),
        (
            "通用 1,4-二酮与氨 Paal-Knorr 缩合制 NH-吡咯 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6]>>[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[nH]1",
            {"N": 1.0}, {"O": 2.0},
            "acid:general", False, 323.15, 413.15, 0.058, 0.86, -48.0, False,
            {"priority": 252},
        ),
        (
            "通用酚与 β-酮酸酯 Pechmann 缩合制香豆素 (RDKit 推演)",
            "[c:1]1([OH1:7])[cH1:2][c:3][c:4][c:5][c:6]1.[#6:8][C:9](=O)[CH2:10][C:11](=O)[O:12][CX4:13]>>[c:1]12[c:2]([c:9]([#6:8])=[cH1:10][c:11](=O)[o:7]1)[c:3][c:4][c:5][c:6]2.[OH1:12][C:13]",
            {}, {"O": 1.0},
            "O=S(=O)(O)O", False, 293.15, 383.15, 0.056, 0.86, -52.0, False,
            {"priority": 256},
        ),
        (
            "通用芳胺与丙烯醛 Skraup 氧化环化制喹啉 (RDKit 推演)",
            "[c:1]1([NH2:7])[cH1:2][c:3][c:4][c:5][c:6]1.[CH2:8]=[CH1:9][CH1:10]=O>>[c:1]12[n:7][cH1:8][cH1:9][cH1:10][c:2]1[c:3][c:4][c:5][c:6]2",
            {"O=O": 0.5}, {"O": 2.0},
            "O=S(=O)(O)O", False, 373.15, 453.15, 0.050, 0.78, -145.0, False,
            {"priority": 254},
        ),
        (
            "通用 N-芳乙基酰胺 Bischler-Napieralski POCl3 环化制 3,4-二氢异喹啉 (RDKit 推演)",
            "[c:1]1([CH2:7][CH2:8][NH1:9][C:10](=O)[#6:11])[cH1:2][c:3][c:4][c:5][c:6]1>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[C:10]([#6:11])=[N:9][CH2:8][CH2:7]2",
            {"O=P(Cl)(Cl)Cl": 1.0}, {"O=P(O)(Cl)Cl": 1.0, "Cl": 1.0},
            None, True, 343.15, 423.15, 0.058, 0.86, -68.0, True,
            {"priority": 260},
        ),
        (
            "通用 3,4-二氢异喹啉 Pd/C 脱氢芳构化制异喹啉 (RDKit 推演)",
            "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[C:10]([#6:11])=[N:9][CH2:8][CH2:7]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[c:10]([#6:11])[n:9][cH1:8][cH1:7]2",
            {}, {"[H][H]": 1.0},
            "Pd/C", False, 423.15, 553.15, 0.050, 0.86, 44.0, True,
            {"priority": 256},
        ),
        (
            "通用 2-芳乙胺与醛 Pictet-Spengler 环化制四氢异喹啉 (RDKit 推演)",
            "[c:1]1([CH2:7][CH2:8][NH2:9])[cH1:2][c:3][c:4][c:5][c:6]1.[#6,#1:10][CH1:11]=O>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:11]([#6,#1:10])[NH1:9][CH2:8][CH2:7]2",
            {}, {"O": 1.0},
            "acid:general", False, 323.15, 413.15, 0.056, 0.84, -46.0, False,
            {"priority": 252},
        ),
        (
            "通用 Biginelli 芳醛+乙酰乙酸乙酯+尿素多组分制二氢嘧啶酮 (RDKit 推演)",
            "[c:1][CH1:2]=O.CCOC(=O)[CH2:3][C:4](=O)[CH3:5]>>CCOC(=O)C1=C([CH3:5])NC(=O)N[CH1:2]1[c:1]",
            {"NC(N)=O": 1.0}, {"O": 2.0},
            "acid:general", False, 333.15, 403.15, 0.056, 0.84, -64.0, False,
            {"priority": 258},
        ),
        (
            "通用 Hantzsch 醛+乙酰乙酸乙酯+氨多组分制 1,4-二氢吡啶 (RDKit 推演)",
            "[#6:1][CH1:2]=O>>CCOC(=O)C1=C(C)NC(C)=C(C(=O)OCC)[CH1:2]1[#6:1]",
            {"CCOC(=O)CC(C)=O": 2.0, "N": 1.0}, {"O": 3.0},
            None, False, 333.15, 403.15, 0.054, 0.82, -78.0, False,
            {"priority": 252},
        ),
        (
            "通用 Pauson-Khand 炔+烯+CO [2+2+1] 环加成制 2-环戊烯酮 (RDKit 推演)",
            "[#6:1][C:2]#[CH1:3].[#6:4][CH1:5]=[CH2:6]>>O=C1[C:2]([#6:1])=[C:3][C:5]([#6:4])[C:6]1",
            {"[C-]#[O+]": 1.0}, {},
            None, True, 333.15, 423.15, 0.050, 0.78, -112.0, False,
            {"priority": 248},
        ),
        (
            "通用 α,β-不饱和酮 Corey-Chaykovsky 环丙烷化 (RDKit 推演)",
            "[#6:1][CH1:2]=[CH1:3][C:4](=O)[#6:5]>>[#6:1][C:2]1[CH2][C:3]1[C:4](=O)[#6:5]",
            {"C[S+](C)C.[I-]": 1.0, "[Na+].[H-]": 1.0}, {"CSC": 1.0, "[I-].[Na+]": 1.0, "[H][H]": 1.0},
            None, True, 273.15, 343.15, 0.062, 0.86, -118.0, True,
            {"priority": 256},
        ),
        (
            "通用 1,4-二酮分子内羟醛缩合脱水制 2-环戊烯酮 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[CH3:6]>>[#6:1][C:2]1=[C:6][C:5](=O)[C:4][C:3]1",
            {}, {"O": 1.0},
            "base:strong", False, 323.15, 413.15, 0.056, 0.84, -36.0, False,
            {"priority": 246},
        ),
        (
            "通用 1,5-二酮分子内羟醛缩合脱水制 2-环己烯酮 (RDKit 推演)",
            "[#6:1][C:2](=O)[CH2:3][CH2:4][CH2:7][C:5](=O)[CH3:6]>>[#6:1][C:2]1=[C:6][C:5](=O)[C:7][C:4][C:3]1",
            {}, {"O": 1.0},
            "base:strong", False, 323.15, 413.15, 0.056, 0.85, -38.0, False,
            {"priority": 246},
        ),
        (
            "通用 1,6-二酯 Acyloin 还原关环制 2-羟基环己酮 (RDKit 推演)",
            "CCOC(=O)[CH2:1][CH2:2][CH2:3][CH2:4]C(=O)OCC>>O=C1[CH2:1][CH2:2][CH2:3][CH2:4][CH1]1O",
            {"[Na]": 4.0, "Cl": 4.0}, {"CCO": 2.0, "[Cl-].[Na+]": 4.0},
            None, True, 333.15, 423.15, 0.052, 0.78, -280.0, False,
            {"priority": 250},
        ),
        (
            "通用 1,5-二酯 Acyloin 还原关环制 2-羟基环戊酮 (RDKit 推演)",
            "CCOC(=O)[CH2:1][CH2:2][CH2:3]C(=O)OCC>>O=C1[CH2:1][CH2:2][CH2:3][CH1]1O",
            {"[Na]": 4.0, "Cl": 4.0}, {"CCO": 2.0, "[Cl-].[Na+]": 4.0},
            None, True, 333.15, 423.15, 0.052, 0.78, -276.0, False,
            {"priority": 250},
        ),
        (
            "通用 1-四氢萘醇酸催化脱水制 1,2-二氢萘 (Haworth / RDKit 推演)",
            "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:7](O)[CH2:8][CH2:9][CH2:10]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:7]=[CH1:8][CH2:9][CH2:10]2",
            {}, {"O": 1.0},
            "acid:dehydration", False, 343.15, 443.15, 0.062, 0.88, 12.0, False,
            {"priority": 252},
        ),
        (
            "通用 1,2-二氢萘 Pd/C 脱氢芳构化制萘 (Haworth / RDKit 推演)",
            "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:7]=[CH1:8][CH2:9][CH2:10]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[cH1:7][cH1:8][cH1:9][cH1:10]2",
            {}, {"[H][H]": 1.0},
            "Pd/C", False, 423.15, 563.15, 0.052, 0.88, 42.0, True,
            {"priority": 256},
        ),
        (
            "通用 4-芳基丁酰氯分子内 Friedel-Crafts 酰基化制 1-四氢萘酮 (Haworth / RDKit 推演)",
            "O=C(Cl)[CH2:1][CH2:2][CH2:3][c:4]1[cH1:5][c:6][c:7][c:8][c:9]1>>O=C1[C:1][C:2][C:3][c:4]2[c:5]1[c:6][c:7][c:8][c:9]2",
            {}, {"Cl": 1.0},
            "AlCl3", True, 273.15, 363.15, 0.064, 0.90, -52.0, True,
            {"priority": 266},
        ),
        (
            "通用 3-芳基丙酰氯分子内 Friedel-Crafts 酰基化制 1-茚满酮 (RDKit 推演)",
            "O=C(Cl)[CH2:1][CH2:2][c:4]1[cH1:5][c:6][c:7][c:8][c:9]1>>O=C1[C:1][C:2][c:4]2[c:5]1[c:6][c:7][c:8][c:9]2",
            {}, {"Cl": 1.0},
            "AlCl3", True, 273.15, 363.15, 0.064, 0.90, -50.0, True,
            {"priority": 266},
        ),
    ]


def _build_v45_retro_and_naming_templates():
    """v45 经典反应正向模板补全：Dakin 氧化、苯酚羟化、芳磺酸碱熔、苯醌氧化还原、酰亚胺、芳肼、未取代异喹啉、伯胺甲酰化与愈创木酚对位 RT"""
    return [
        (
            "通用邻羟基芳醛 Dakin 氧化制邻苯二酚 (RDKit 推演)",
            "[c:1]([OH1])[c:2]([CH1]=O)>>[c:1]([OH1])[c:2]([OH1])",
            {"OO": 1.0, "[Na+].[OH-]": 1.0}, {"O=C[O-].[Na+]": 1.0, "O": 1.0},
            None, False, 293.15, 363.15, 0.062, 0.88, -95.0, False,
            {"priority": 266},
        ),
        (
            "通用对羟基芳醛 Dakin 氧化制对苯二酚 (RDKit 推演)",
            "[c:1]1([OH1])[c:2][c:3][c:4]([CH1]=O)[c:5][c:6]1>>[c:1]1([OH1])[c:2][c:3][c:4]([OH1])[c:5][c:6]1",
            {"OO": 1.0, "[Na+].[OH-]": 1.0}, {"O=C[O-].[Na+]": 1.0, "O": 1.0},
            None, False, 293.15, 363.15, 0.062, 0.88, -95.0, False,
            {"priority": 266},
        ),
        (
            "通用苯酚 H2O2 催化直接羟化制邻苯二酚 (RDKit 推演)",
            "[c:1]([OH1])[cH1:2]>>[c:1]([OH1])[c:2]([OH1])",
            {"OO": 1.0}, {"O": 1.0},
            "FeSO4", False, 313.15, 373.15, 0.045, 0.72, -120.0, False,
            {"priority": 240},
        ),
        (
            "通用芳磺酸 NaOH 高温碱熔制酚 (ArSO3H + 2 NaOH -> ArOH + Na2SO3 + H2O / RDKit 推演)",
            "[c:1]S(=O)(=O)O>>[c:1]O",
            {"[Na+].[OH-]": 2.0}, {"O=S([O-])[O-].[Na+].[Na+]": 1.0, "O": 1.0},
            None, False, 473.15, 623.15, 0.055, 0.85, -80.0, False,
            {"priority": 262},
        ),
        (
            "通用对苯二酚空气氧化制对苯醌 (RDKit 推演)",
            "[c:1]1([OH1])[c:2][c:3][c:4]([OH1])[c:5][c:6]1>>O=[C:1]1[CH1:2]=[CH1:3][C:4](=O)[CH1:5]=[CH1:6]1",
            {"O=O": 0.5}, {"O": 1.0},
            None, False, 298.15, 383.15, 0.055, 0.88, -72.0, False,
            {"priority": 260},
        ),
        (
            "通用对苯醌 Pd/C 催化加氢还原制对苯二酚 (RDKit 推演)",
            "O=[C:1]1[CH1:2]=[CH1:3][C:4](=O)[CH1:5]=[CH1:6]1>>[c:1]1([OH1])[c:2][c:3][c:4]([OH1])[c:5][c:6]1",
            {"[H][H]": 1.0}, {},
            "cat:pd", False, 283.15, 363.15, 0.072, 0.94, -68.0, False,
            {"priority": 262},
        ),
        (
            "通用芳环环状酸酐与氨气缩合制环状酰亚胺 (RDKit 推演)",
            "[C:1]1(=O)[O][C:2](=O)[c:3][c:4]1>>[C:1]1(=O)[NH1][C:2](=O)[c:3][c:4]1",
            {"N": 1.0}, {"O": 1.0},
            None, False, 393.15, 533.15, 0.058, 0.90, -54.0, False,
            {"priority": 264},
        ),
        (
            "通用脂肪环状酸酐与氨气缩合制环状酰亚胺 (RDKit 推演)",
            "[C:1]1(=O)[O][C:2](=O)[CX4:3][CX4:4]1>>[C:1]1(=O)[NH1][C:2](=O)[CX4:3][CX4:4]1",
            {"N": 1.0}, {"O": 1.0},
            None, False, 393.15, 533.15, 0.056, 0.88, -50.0, False,
            {"priority": 262},
        ),
        (
            "通用芳基重氮盐 Zn/HCl 还原制芳肼 (RDKit 推演)",
            "([c:1][N+]#N.[Cl-])>>[c:1]NN",
            {"[Zn]": 2.0, "Cl": 3.0}, {"Cl[Zn]Cl": 2.0},
            None, False, 265.15, 298.15, 0.056, 0.84, -135.0, False,
            {"salt_ok": True, "priority": 264},
        ),
        (
            "通用伯/仲胺与甲酸脱水缩合制甲酰胺 (RDKit 推演)",
            "[#7;H2,H1:1]>>[#7:1][CH1]=O",
            {"O=CO": 1.0}, {"O": 1.0},
            None, False, 333.15, 433.15, 0.055, 0.86, -24.0, False,
            {"priority": 250},
        ),
        (
            "通用 N-甲酰基芳乙胺 Bischler-Napieralski 环化制 3,4-二氢异喹啉 (RDKit 推演)",
            "[c:1]1([CH2:7][CH2:8][NH1:9][CH1:10]=O)[cH1:2][c:3][c:4][c:5][c:6]1>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:10]=[N:9][CH2:8][CH2:7]2",
            {"O=P(Cl)(Cl)Cl": 1.0}, {"O=P(O)(Cl)Cl": 1.0, "Cl": 1.0},
            None, True, 343.15, 423.15, 0.058, 0.86, -68.0, True,
            {"priority": 262},
        ),
        (
            "通用未取代 3,4-二氢异喹啉 Pd/C 脱氢制异喹啉 (RDKit 推演)",
            "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:10]=[N:9][CH2:8][CH2:7]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[cH1:10][n:9][cH1:8][cH1:7]2",
            {}, {"[H][H]": 1.0},
            "Pd/C", False, 423.15, 553.15, 0.052, 0.86, 44.0, True,
            {"priority": 258},
        ),
        (
            "通用酚类对位 Reimer-Tiemann 甲酰化 (如愈创木酚制香兰素 / RDKit 推演)",
            "[c:1]1([OH1])[c:2][c:3][cH1:4][c:5][c:6]1>>[c:1]1([OH1])[c:2][c:3][c:4](C=O)[c:5][c:6]1",
            {"ClC(Cl)Cl": 1.0, "[Na+].[OH-]": 3.0}, {"[Cl-].[Na+]": 3.0, "O": 2.0},
            None, False, 328.15, 388.15, 0.050, 0.72, -165.0, False,
            {"priority": 248},
        ),
    ]


def _build_v46_carbonate_transesterification_templates():
    """v46 碳酸酯酯交换与环加成模板：邻二酚/1,2-二醇/1,3-二醇环化、链状碳酸酯单步酯交换、环氧化物+CO2 环加成"""
    return [
        (
            "通用邻二酚与二烷基碳酸酯酯交换环化制苯并[1,3]二氧杂环戊烯-2-酮 (RDKit 推演)",
            "[c:1]([OH1:3])[c:2]([OH1:4]).[CX4:5][O:6][C:7](=[O:8])[O:9][CX4:10]>>[c:1]1[c:2][O:4][C:7](=[O:8])[O:3]1.[CX4:5][OH1:6].[CX4:10][OH1:9]",
            {}, {}, "base:mild", False, 333.15, 453.15, 0.056, 0.90, -12.0, False,
            {"priority": 270},
        ),
        (
            "通用 1,2-二醇与二烷基碳酸酯酯交换环化制五元环状碳酸酯 (RDKit 推演)",
            "[CX4:1]([OH1:3])[CX4:2]([OH1:4]).[CX4:5][O:6][C:7](=[O:8])[O:9][CX4:10]>>[CX4:1]1[CX4:2][O:4][C:7](=[O:8])[O:3]1.[CX4:5][OH1:6].[CX4:10][OH1:9]",
            {}, {}, "base:mild", False, 333.15, 453.15, 0.056, 0.90, -10.0, False,
            {"priority": 270},
        ),
        (
            "通用 1,3-二醇与二烷基碳酸酯酯交换环化制六元环状碳酸酯 (RDKit 推演)",
            "[CX4:1]([OH1:4])[CX4:2][CX4:3]([OH1:5]).[CX4:6][O:7][C:8](=[O:9])[O:10][CX4:11]>>[CX4:1]1[CX4:2][CX4:3][O:5][C:8](=[O:9])[O:4]1.[CX4:6][OH1:7].[CX4:11][OH1:10]",
            {}, {}, "base:mild", False, 333.15, 453.15, 0.052, 0.88, -8.0, False,
            {"priority": 268},
        ),
        (
            "通用链状碳酸酯与醇/酚单步酯交换 (RDKit 推演)",
            "[#6;!$(C=O):1][O;!R:2][C;!R:3](=[O:4])[O;!R:5][CX4:6].[#6;!$(C=O):7][OH1:8]>>[#6:1][O:2][C:3](=[O:4])[O:8][#6:7].[OH1:5][CX4:6]",
            {}, {}, "base:mild", False, 333.15, 453.15, 0.048, 0.88, -4.0, False,
            {"priority": 255},
        ),
        (
            "通用芳基碳酸酯与醇/酚酯交换 (芳氧基离去 / RDKit 推演)",
            "[#6;!$(C=O):1][O;!R:2][C;!R:3](=[O:4])[O;!R:5][c:6].[#6;!$(C=O):7][OH1:8]>>[#6:1][O:2][C:3](=[O:4])[O:8][#6:7].[OH1:5][c:6]",
            {}, {}, "base:mild", False, 323.15, 443.15, 0.052, 0.90, -6.0, False,
            {"priority": 254},
        ),
        (
            "通用环氧化物与 CO2 环加成制五元环状碳酸酯 (RDKit 推演)",
            "[CX4:1]1[CX4:2][O:3]1>>[CX4:1]1[CX4:2][O:3]C(=O)O1",
            {"O=C=O": 1.0}, {}, "base:mild", False, 343.15, 443.15, 0.055, 0.92, -92.0, False,
            {"priority": 266},
        ),
    ]


def _build_v47_intramol_williamson_templates():
    """v47 卤代酚/酚盐分子内 Williamson 关环（含碳酸盐弱碱与酚盐直接关环）及邻二酚+二卤甲烷一锅关环"""
    extra = []
    carb_bases = [
        ("K", "O=C([O-])[O-].[K+].[K+]", "O=C([O-])O.[K+]", {"Cl": "[Cl-].[K+]", "Br": "[Br-].[K+]", "I": "[I-].[K+]"}),
        ("Na", "O=C([O-])[O-].[Na+].[Na+]", "O=C([O-])O.[Na+]", {"Cl": "[Cl-].[Na+]", "Br": "[Br-].[Na+]", "I": "[I-].[Na+]"}),
    ]
    for m_name, carb, bicarb, mx_map in carb_bases:
        for x_sym, mx_salt in mx_map.items():
            extra.append((
                f"通用卤代酚 {m_name}2CO3 分子内 Williamson 关环制苯并环醚 (R-{x_sym} / 5/6/7元环 / RDKit 推演)",
                f"([c:1][OH1:2].[CX4;H2,H1:3]{x_sym})>>[c:1][O:2][C:3]",
                {carb: 1.0}, {mx_salt: 1.0, bicarb: 1.0}, None, False, 298.15, 413.15, 0.068, 0.91, -46.0, False,
                {"cyclization": True, "allowed_rings": (5, 6, 7), "priority": 315},
            ))
    for m_name, m_ion_inner, mx_map in [
        ("Na", "Na+", {"Cl": "[Cl-].[Na+]", "Br": "[Br-].[Na+]", "I": "[I-].[Na+]"}),
        ("K", "K+", {"Cl": "[Cl-].[K+]", "Br": "[Br-].[K+]", "I": "[I-].[K+]"}),
        ("Li", "Li+", {"Cl": "[Cl-].[Li+]", "Br": "[Br-].[Li+]", "I": "[I-].[Li+]"}),
    ]:
        for x_sym in ("Cl", "Br", "I"):
            extra.append((
                f"通用卤代酚盐/醇盐分子内 Williamson 直接关环制环醚 ({m_name}盐 / R-{x_sym} / RDKit 推演)",
                f"([#6;!$(C=O):1][O-:2].[CX4;H2,H1:3]{x_sym}.[{m_ion_inner}:4])>>[#6:1][O+0:2][C:3].([{x_sym}-].[{m_ion_inner}:4])",
                {}, {}, None, False, 288.15, 403.15, 0.072, 0.92, -48.0, False,
                {"salt_ok": True, "cyclization": True, "allowed_rings": (3, 5, 6, 7), "priority": 320},
            ))
    for m_name, carb, bicarb, mx_map in carb_bases:
        for dihalo, x_sym in (("ClCCl", "Cl"), ("BrCBr", "Br"), ("ICI", "I")):
            extra.append((
                f"通用邻二酚与二卤甲烷 {m_name}2CO3 一锅缩合制 1,3-苯并二氧杂环戊烯 ({dihalo} / RDKit 推演)",
                "[c:1]([OH1:3])[c:2]([OH1:4])>>[c:1]1[c:2][O:4]C[O:3]1",
                {dihalo: 1.0, carb: 2.0}, {mx_map[x_sym]: 2.0, bicarb: 2.0}, None, False, 313.15, 413.15, 0.056, 0.88, -62.0, False,
                {"priority": 268},
            ))
    return extra


# 将长线合成桥接模板、P2 全机理模板、碳负离子与非亲核碱模板、经典逆合成补强模板、酸酐/二元酸/重排/成环模板、v45 补全模板、v46 碳酸酯酯交换模板及 v47 分子内关环模板插入到第 21 节兜底淬灭之前
_quench_tail = RAW_TEMPLATES[-4:]
RAW_TEMPLATES = (
    RAW_TEMPLATES[:-4]
    + _build_long_chain_templates()
    + _build_p2_mechanism_templates()
    + _build_carbanion_and_base_templates()
    + _build_retro_powerup_templates()
    + _build_anhydride_and_diacid_templates()
    + _build_rearrangement_and_cyclization_templates()
    + _build_v45_retro_and_naming_templates()
    + _build_v46_carbonate_transesterification_templates()
    + _build_v47_intramol_williamson_templates()
    + _quench_tail
)


def compile_templates():
    compiled = []
    for idx, item in enumerate(RAW_TEMPLATES):
        opts = {}
        if len(item) == 13:
            name, smarts, co_r, byp, cat, ws, tmin, tmax, rate, yld, dh, gas, opts = item
        else:
            name, smarts, co_r, byp, cat, ws, tmin, tmax, rate, yld, dh, gas = item
        rxn = rdChemReactions.ReactionFromSmarts(smarts)
        if rxn is None:
            continue
        salt_ok = bool(opts.get("salt_ok", False))
        if not salt_ok and ("." in smarts.split(">>")[0] and any(tok in smarts.split(">>")[0] for tok in ("[O-]", "[C-]", "[CH-]", "[CH2-]", "[cH-]", "[N+]", "[P+]", "[S+]", "[Cl-]", "[Br-]", "[I-]", "[Na+]", "[K+]", "[Li+]"))):
            salt_ok = True
        # 一次性预编译并规范化共试剂/副产物主键（对齐 reactions.db），避免非规范键失配
        norm_co_r = {}
        co_reagents_canon = []
        co_elements = set()
        for cr_sm, coeff in co_r.items():
            cr_mol = Chem.MolFromSmiles(cr_sm)
            cr_can = Chem.MolToSmiles(cr_mol, canonical=True) if cr_mol else cr_sm
            cr_db = _to_db_key(cr_can)
            norm_co_r[cr_db] = norm_co_r.get(cr_db, 0.0) + coeff
            co_reagents_canon.append((cr_db, cr_can, coeff))
            if cr_mol is not None:
                for _a in cr_mol.GetAtoms():
                    _sym = _a.GetSymbol()
                    if _sym != "H":
                        co_elements.add(_sym)
        norm_byp = {}
        for bp_sm, coeff in byp.items():
            bp_mol = Chem.MolFromSmiles(bp_sm)
            bp_can = Chem.MolToSmiles(bp_mol, canonical=True) if bp_mol else bp_sm
            bp_db = _to_db_key(bp_can)
            norm_byp[bp_db] = norm_byp.get(bp_db, 0.0) + coeff
        compiled.append({
            "idx": idx,
            "name": name,
            "smarts": smarts,
            "rxn": rxn,
            "n_reactants": rxn.GetNumReactantTemplates(),
            "co_reagents": norm_co_r,
            "co_reagents_canon": co_reagents_canon,
            "co_elements": frozenset(co_elements),
            "byproducts": norm_byp,
            "catalyst": cat,
            "water_sensitive": ws,
            "min_temp_k": tmin,
            "max_temp_k": tmax,
            "base_rate": rate,
            "yield_ratio": yld,
            "enthalpy_kj": dh,
            "releases_gas": gas,
            "sub_coeff": float(opts.get("sub_coeff", 1.0)),
            "prod_coeff": float(opts.get("prod_coeff", opts.get("sub_coeff", 1.0))),
            "salt_ok": salt_ok,
            "allow_self": bool(opts.get("allow_self", False)),
            "same_reactant_only": bool(opts.get("same_reactant_only", False)),
            "cis_diacid_only": bool(opts.get("cis_diacid_only", False)),
            "cyclization": bool(opts.get("cyclization", False)),
            "allowed_rings": tuple(opts.get("allowed_rings", (3, 4, 5, 6, 7))),
            "priority": int(opts.get("priority", 0)),
            "regio": opts.get("regio"),
        })
    return compiled


TEMPLATES = compile_templates()
TEMPLATES_BY_IDX = {t["idx"]: t for t in TEMPLATES}


# ==================== 芳环亲电取代 (EAS) 电子效应、定位效应与空间位阻引擎 ====================
_PAT_NO2 = Chem.MolFromSmarts("[$([NX3](=O)=O),$([NX3+](=O)[O-])]!@c")
_PAT_CN = Chem.MolFromSmarts("C#N")
_PAT_SO3H = Chem.MolFromSmarts("S(=O)(=O)O")
_PAT_CF3 = Chem.MolFromSmarts("[CX4](F)(F)F")
_PAT_EWG_CARB = Chem.MolFromSmarts("[CX3](=O)[O,C,H,N,Cl]")
_PAT_DIAZO = Chem.MolFromSmarts("[N+]#N")
_PAT_FREE_ANILINE = Chem.MolFromSmarts("[c][NH2,NH1X3;!$(NC=O)]")

EAS_TEMPLATE_KINDS = {
    "通用芳环混酸硝化 (RDKit 推演)": "nitration",
    "通用芳环催化溴代 (RDKit 推演)": "halogenation",
    "通用芳环催化氯代 (RDKit 推演)": "halogenation",
    "通用 Friedel-Crafts 芳环酰基化 (RDKit 推演)": "fc_acylation",
    "通用 Friedel-Crafts 芳环/富电子杂芳环酸酐酰基化 (RDKit 推演)": "fc_acylation",
    "通用 Friedel-Crafts 芳环烷基化 (RDKit 推演)": "fc_alkylation",
    "通用 Friedel-Crafts 芳环烷基化 (R-Cl / RDKit 推演)": "fc_alkylation",
    "通用 Friedel-Crafts 芳环烷基化 (R-Br / RDKit 推演)": "fc_alkylation",
    "通用芳环浓硫酸磺化 (RDKit 推演)": "sulfonation",
    "通用富电子芳环 Vilsmeier-Haack 无水甲酰化第一步 (DMF/POCl3 制亚胺盐 / RDKit 推演)": "vilsmeier",
    "通用芳环 Gattermann-Koch 高压甲酰化 (CO/AlCl3/CuCl / RDKit 推演)": "fc_acylation",
}


def _classify_ring_substituent(mol, ring_set, ring_atom_idx):
    """
    判定连接在芳环碳 ring_atom_idx 上的环外取代基类别：
    返回 (role, bulky):
      role in {'strong_act', 'weak_act', 'halogen', 'strong_ewg', 'none'}
      bulky: True 表示体积较大易造成邻位双夹位阻（如 -NO2, -SO3H, -Br, -I, 叔丁基等）
    """
    atom = mol.GetAtomWithIdx(ring_atom_idx)
    ext_neighbors = [nb for nb in atom.GetNeighbors() if nb.GetIdx() not in ring_set]
    if not ext_neighbors:
        return "none", False

    # 仅取第一环外原子判断电子效应
    nb = ext_neighbors[0]
    sym = nb.GetSymbol()
    # 1. 强吸电子钝化基（间位定位）：-NO2, -[N+]#N, -SO3H, -C(=O)X, -CN, -CF3
    if sym == "N":
        # 检查是否硝基（连 2 个 O）或重氮基（三键 N）或带正电
        o_count = sum(1 for x in nb.GetNeighbors() if x.GetSymbol() == "O")
        has_triple_n = any(b.GetBondType() == Chem.BondType.TRIPLE for b in nb.GetBonds())
        if o_count >= 2 or has_triple_n or nb.GetFormalCharge() > 0:
            return "strong_ewg", True
        # 酰苯胺 -NHCOR 或 芳胺 -NH2/-NR2：强活化邻对位定位
        return "strong_act", (nb.GetDegree() >= 3)
    if sym == "S":
        o_count = sum(1 for x in nb.GetNeighbors() if x.GetSymbol() == "O")
        if o_count >= 2:
            return "strong_ewg", True
        return "strong_act", False
    if sym == "O":
        return "strong_act", False
    if sym in ("F", "Cl", "Br", "I"):
        return "halogen", (sym in ("Br", "I"))
    if sym == "C":
        # 检查 -CN, -C(=O)X, -CF3
        has_triple_n = any(
            b.GetBondType() == Chem.BondType.TRIPLE and b.GetOtherAtom(nb).GetSymbol() == "N"
            for b in nb.GetBonds()
        )
        has_double_o = any(
            b.GetBondType() == Chem.BondType.DOUBLE and b.GetOtherAtom(nb).GetSymbol() == "O"
            for b in nb.GetBonds()
        )
        f_count = sum(1 for x in nb.GetNeighbors() if x.GetSymbol() == "F")
        if has_triple_n or has_double_o or f_count >= 2:
            return "strong_ewg", (has_double_o or f_count >= 3)
        # 烷基/芳基：弱活化邻对位定位（叔丁基等支链碳为大位阻）
        heavy_deg = sum(1 for x in nb.GetNeighbors() if x.GetIdx() != ring_atom_idx and x.GetSymbol() != "H")
        return "weak_act", (heavy_deg >= 3)
    return "none", False


def _analyze_aromatic_ring(mol, ring):
    """统计指定 5 元或 6 元芳环上的活化基、卤素、强吸电子基与环内杂原子特征（区分吡啶型缺电子环与呋喃/吡咯/噻吩型富电子环）"""
    ring_set = set(ring)
    counts = {
        "ring_len": len(ring),
        "is_pyridine_like": False,
        "is_electron_rich_5": False,
        "hetero_indices": set(),
        "strong_act": 0,
        "weak_act": 0,
        "halogen": 0,
        "strong_ewg": 0,
        "no2": 0,
        "so3h": 0,
        "acyl": 0,
        "free_amine": 0,
        "roles": {},
        "bulky": {},
    }
    for idx in ring:
        atom = mol.GetAtomWithIdx(idx)
        asym = atom.GetSymbol()
        if asym in ("N", "O", "S"):
            counts["hetero_indices"].add(idx)
            if len(ring) == 6 and asym == "N" and atom.GetTotalNumHs() == 0:
                counts["is_pyridine_like"] = True
            elif len(ring) == 5 and (asym in ("O", "S") or (asym == "N" and atom.GetTotalNumHs() >= 1)):
                counts["is_electron_rich_5"] = True
        role, bulky = _classify_ring_substituent(mol, ring_set, idx)
        counts["roles"][idx] = role
        counts["bulky"][idx] = bulky
        if role != "none":
            counts[role] += 1
        for nb in atom.GetNeighbors():
            if nb.GetIdx() in ring_set:
                continue
            sym = nb.GetSymbol()
            if sym == "N":
                o_cnt = sum(1 for x in nb.GetNeighbors() if x.GetSymbol() == "O")
                if o_cnt >= 2:
                    counts["no2"] += 1
                elif nb.GetFormalCharge() == 0 and not any(
                    x.GetSymbol() == "C" and any(b.GetBondType() == Chem.BondType.DOUBLE and b.GetOtherAtom(x).GetSymbol() == "O" for b in x.GetBonds())
                    for x in nb.GetNeighbors()
                ):
                    counts["free_amine"] += 1
            elif sym == "S" and sum(1 for x in nb.GetNeighbors() if x.GetSymbol() == "O") >= 2:
                counts["so3h"] += 1
            elif sym == "C" and any(b.GetBondType() == Chem.BondType.DOUBLE and b.GetOtherAtom(nb).GetSymbol() == "O" for b in nb.GetBonds()):
                counts["acyl"] += 1
    return counts


def _is_ring_eligible_for_eas(counts, eas_kind, temp_k):
    """严格基于真实有机化学电子效应判断某芳环能否发生指定 EAS 反应"""
    ewg = counts["strong_ewg"]
    s_act = counts["strong_act"]
    w_act = counts["weak_act"]
    hal = counts["halogen"]
    no2 = counts["no2"]

    # 铁律 0：吡啶/嘧啶/吡嗪等缺电子 6 元含氮杂芳环在常规温度 (<277°C) 极度钝化，严禁混酸硝化、傅克、卤代、磺化！
    if counts.get("is_pyridine_like"):
        return False

    # 富电子 5 元杂芳环（呋喃/吡咯/噻吩）：极易发生 α-位亲电取代（酰基化/Vilsmeier/卤代等）
    if counts.get("is_electron_rich_5"):
        if eas_kind == "vilsmeier":
            return ewg == 0
        if eas_kind == "fc_acylation":
            return counts["acyl"] == 0 and ewg == 0
        if eas_kind == "halogenation":
            return hal < 2 and ewg == 0
        if eas_kind == "nitration":
            return no2 == 0 and ewg == 0
        return False

    if eas_kind == "vilsmeier":
        # Vilsmeier-Haack 需要富电子芳环，允许 N,N-二甲基苯胺、苯甲醚、苯酚等，禁止强吸电子钝化环
        return ewg == 0 and (s_act >= 1 or w_act >= 1 or counts["free_amine"] >= 1)

    if eas_kind in ("fc_acylation", "fc_alkylation"):
        # 铁律 1：含任意强钝化基（硝基/氰基/磺酸基/羰基/羧基/CF3）或游离碱性芳胺绝不能 Friedel-Crafts！
        if ewg >= 1 or counts["free_amine"] >= 1:
            return False
        if eas_kind == "fc_acylation" and counts["acyl"] >= 1:
            return False
        if eas_kind == "fc_alkylation" and w_act >= 3:
            return False
        return True

    if eas_kind == "nitration":
        # 铁律 2：任何苯环已达 3 个硝基（如 TNT、苦味酸）或 >=3 个强吸电子基，严禁继续硝化！
        if no2 >= 3 or ewg >= 3:
            return False
        # 无活化基的芳环（苯/硝基苯/氯苯/苯甲酸）：常规混酸最多二硝化（禁止三硝化）
        if s_act == 0 and w_act == 0 and ewg >= 2:
            return False
        # 仅有弱活化基（如甲苯/DNT）：第 3 个硝基需要高温 >=85°C，低温不允许乱上
        if s_act == 0 and w_act >= 1 and ewg >= 2 and temp_k < 358.15:
            return False
        # 环上已有 4+ 非氢取代基时空间位阻极高，常规混酸不继续硝化
        if (s_act + w_act + hal + ewg) >= 4:
            return False
        return True

    if eas_kind == "halogenation":
        # 铁律 3：>=2 个强吸电子基极度钝化不能催化卤代；限制无限多卤代
        if ewg >= 2:
            return False
        max_hal = 3 if s_act >= 1 else 2
        if hal >= max_hal:
            return False
        return True

    if eas_kind == "sulfonation":
        # 铁律 4：已有磺酸基或 >=2 强吸电子基时不再无限磺化
        if counts["so3h"] >= 1 or ewg >= 2:
            return False
        return True

    return True


def _pick_best_eas_product(reactant_mol, prod_sets, eas_kind, temp_k, co_reagents, can_reactant, specs=(), sub_coeff=1.0):
    """
    结合电子效应、邻对位/间位定位效应、5 元杂芳环 α-位优先、萘等稠环 α/β 规则与空间位阻，
    仅对“新引入的取代位点 (old_mapno == 1)”精确打分：
    1. 拦截一切化学上不可发生的过度取代/强钝化芳环/缺电子吡啶环反应（含盐底物同样受限）
    2. 选出定位效应与位阻最合理的有机主产物（4-溴苯酚+Br2→2,4-二溴苯酚；萘+Br2→α-溴萘）
    """
    ri_r = reactant_mol.GetRingInfo()
    r_rings = [
        ring for ring in ri_r.AtomRings()
        if len(ring) in (5, 6) and all(reactant_mol.GetAtomWithIdx(i).GetIsAromatic() for i in ring)
    ]
    if not r_rings:
        return None
    ring_eligible = []
    for ring in r_rings:
        cnt = _analyze_aromatic_ring(reactant_mol, ring)
        if _is_ring_eligible_for_eas(cnt, eas_kind, temp_k):
            ring_eligible.append(set(ring))
    if not ring_eligible:
        return None

    best_score = -1e9
    best_pmap = None
    seen_cans = set()

    for pset in prod_sets:
        if not pset or pset[0] is None:
            continue
        raw_p = _safe_sanitize_product(pset[0])
        if raw_p is None:
            continue

        # 精确锁定本次被亲电试剂进攻的唯一新位点 (old_mapno == 1)
        attacked_idx = None
        react_idx = None
        for atom in raw_p.GetAtoms():
            if atom.HasProp("old_mapno") and atom.GetIntProp("old_mapno") == 1:
                attacked_idx = atom.GetIdx()
                if atom.HasProp("react_atom_idx"):
                    react_idx = atom.GetIntProp("react_atom_idx")
                break
        if attacked_idx is None:
            continue
        # 确认被进攻原子所属的原反应物芳环本身满足 EAS 活性要求（防止 1-硝基萘在钝化环上反应）
        if react_idx is not None and not any(react_idx in er for er in ring_eligible):
            continue

        if specs:
            pmap = _reattach_spectators(pset, specs, co_reagents, sub_coeff=sub_coeff)
        else:
            pmap = canonicalize_product_mols(pset, co_reagents, sub_coeff=sub_coeff)
        if not pmap or set(pmap.keys()) == {can_reactant}:
            continue
        main_sm = next(iter(pmap.keys()))
        if main_sm in seen_cans:
            continue
        seen_cans.add(main_sm)

        p_rings = [
            ring for ring in raw_p.GetRingInfo().AtomRings()
            if len(ring) in (5, 6) and all(raw_p.GetAtomWithIdx(i).GetIsAromatic() for i in ring)
        ]
        if not p_rings:
            continue

        # 仅在包含新位点 attacked_idx 的芳环上计算该位点的定位得分
        target_ring = None
        for ring in p_rings:
            if attacked_idx in ring:
                target_ring = list(ring)
                break
        if target_ring is None:
            continue

        pcnt = _analyze_aromatic_ring(raw_p, target_ring)
        if pcnt["is_pyridine_like"]:
            continue
        if eas_kind == "nitration" and (pcnt["no2"] >= 4 or pcnt["strong_ewg"] >= 4):
            continue
        if eas_kind == "halogenation" and pcnt["halogen"] >= 4:
            continue
        if eas_kind in ("fc_acylation", "vilsmeier") and pcnt["strong_ewg"] >= 2:
            continue
        if eas_kind == "fc_alkylation" and pcnt["strong_ewg"] >= 1:
            continue

        rlen = len(target_ring)
        pos_i = target_ring.index(attacked_idx)
        score = 0.0
        left_idx = target_ring[(pos_i - 1) % rlen]
        right_idx = target_ring[(pos_i + 1) % rlen]

        # 富电子 5 元杂芳环（呋喃/吡咯/噻吩）：直接与环内 O/S/N 相邻的 C-2/C-5 (α-位) 绝对优先！
        if pcnt["is_electron_rich_5"]:
            if left_idx in pcnt["hetero_indices"] or right_idx in pcnt["hetero_indices"]:
                score += 10.0
            else:
                score += 1.0
        else:
            if pcnt["bulky"][left_idx] and pcnt["bulky"][right_idx]:
                score -= 18.0
                if pcnt["roles"][left_idx] == "strong_ewg" and pcnt["roles"][right_idx] == "strong_ewg":
                    score -= 40.0
            for pos_j, other_idx in enumerate(target_ring):
                if pos_j == pos_i:
                    continue
                other_role = pcnt["roles"][other_idx]
                if other_role == "none":
                    continue
                dist = min((pos_i - pos_j) % 6, (pos_j - pos_i) % 6)
                if other_role == "strong_act":
                    score += (6.5 if dist == 3 else (3.5 if dist == 1 else -3.5))
                elif other_role == "weak_act":
                    score += (5.0 if dist == 3 else (2.5 if dist == 1 else -2.5))
                elif other_role == "halogen":
                    score += (4.0 if dist == 3 else (1.5 if dist == 1 else -2.5))
                elif other_role == "strong_ewg":
                    score += (4.5 if dist == 2 else (-5.5 if dist == 3 else -7.5))

            # 稠环芳烃（如萘环）α / β 选择性：紧邻桥头碳为 α 位（常规动力学主产物），高温磺化偏向 β 位
            ring_set = set(target_ring)
            bridge_indices = set()
            for other_r in p_rings:
                if set(other_r) != ring_set:
                    shared = ring_set & set(other_r)
                    if len(shared) >= 2:
                        bridge_indices |= shared
            if bridge_indices:
                is_alpha = (left_idx in bridge_indices or right_idx in bridge_indices)
                if eas_kind == "sulfonation" and temp_k >= 413.15:
                    score += (3.5 if not is_alpha else -1.0)
                else:
                    score += (3.5 if is_alpha else -1.0)

        # 若唯一可能的新位点严重违背电子定位与位阻（得分极低），则判定反应实际不可发生
        if score < -15.0:
            continue
        if score > best_score:
            best_score = score
            best_pmap = pmap

    return best_pmap


def _carbon_cation_stability(mol, atom_idx):
    """估算烯碳形成碳正离子的相对稳定性分值（马氏规则判定）"""
    atom = mol.GetAtomWithIdx(atom_idx)
    heavy_deg = sum(1 for nb in atom.GetNeighbors() if nb.GetSymbol() != "H")
    score = heavy_deg * 10.0
    for nb in atom.GetNeighbors():
        if nb.GetIsAromatic():
            score += 15.0
        elif nb.GetSymbol() in ("O", "N", "S"):
            score += 14.0
        elif any(b.GetBondType() in (Chem.BondType.DOUBLE, Chem.BondType.TRIPLE) and b.GetOtherAtom(nb).GetIdx() != atom_idx for b in nb.GetBonds()):
            score += 12.0
    return score


def _bv_migratory_score(mol, atom_idx):
    """Baeyer-Villiger 迁移能力排序：3° 烷基 > 芳基 > 2° 烷基 > 苄基 > 1° 烷基 > 甲基"""
    atom = mol.GetAtomWithIdx(atom_idx)
    if atom.GetIsAromatic():
        sc = 32.0
        for nb in atom.GetNeighbors():
            if nb.GetIsAromatic():
                continue
            sym = nb.GetSymbol()
            if sym in ("O", "N"):
                sc += 4.0
            elif sym == "C" and any(b.GetBondType() == Chem.BondType.DOUBLE and b.GetOtherAtom(nb).GetSymbol() == "O" for b in nb.GetBonds()):
                sc -= 6.0
        return sc
    n_h = atom.GetTotalNumHs()
    if n_h == 0:
        return 40.0  # 3° 烷基
    if n_h == 1:
        return 30.0  # 2° 烷基 / 环己基
    if n_h == 2:
        has_aryl = any(nb.GetIsAromatic() for nb in atom.GetNeighbors())
        return 25.0 if has_aryl else 15.0  # 苄基 vs 1° 烷基
    return 5.0  # 甲基


def _score_regio_pset(raw_p, ref_mol, regio_spec):
    """依据反应物原子溯源 (old_mapno / react_atom_idx) 评估非 EAS 候选产物的区域选择性得分"""
    mode, mapno = regio_spec
    r_idx = None
    for atom in raw_p.GetAtoms():
        if atom.HasProp("old_mapno") and atom.GetIntProp("old_mapno") == mapno:
            if atom.HasProp("react_atom_idx"):
                r_idx = atom.GetIntProp("react_atom_idx")
            break
    if r_idx is None or r_idx >= ref_mol.GetNumAtoms():
        return 0.0
    ra = ref_mol.GetAtomWithIdx(r_idx)
    if mode == "markovnikov":
        return _carbon_cation_stability(ref_mol, r_idx)
    if mode == "anti_markovnikov":
        return -_carbon_cation_stability(ref_mol, r_idx)
    if mode == "hofmann_e2":
        # 大位阻碱 Hofmann：优先拔取代度更低、H 更多的 β-C (CH3 > CH2 > CH)
        heavy_c = sum(1 for nb in ra.GetNeighbors() if nb.GetSymbol() != "H")
        return ra.GetTotalNumHs() * 10.0 - heavy_c * 3.0
    if mode == "zaitsev_e2":
        # 小位阻碱/酸脱水 Zaitsev：优先形成取代度更高或共轭的烯烃
        heavy_c = sum(1 for nb in ra.GetNeighbors() if nb.GetSymbol() != "H")
        conj = 0.0
        for nb in ra.GetNeighbors():
            if nb.GetIsAromatic():
                conj += 12.0
            elif any(b.GetBondType() in (Chem.BondType.DOUBLE, Chem.BondType.TRIPLE) for b in nb.GetBonds()):
                conj += 10.0
        return heavy_c * 10.0 - ra.GetTotalNumHs() * 5.0 + conj
    if mode == "less_substituted":
        heavy_c = sum(1 for nb in ra.GetNeighbors() if nb.GetSymbol() != "H")
        return ra.GetTotalNumHs() * 10.0 - heavy_c * 5.0
    if mode == "more_substituted":
        return _carbon_cation_stability(ref_mol, r_idx)
    if mode == "bv_migratory":
        return _bv_migratory_score(ref_mol, r_idx)
    return 0.0


def _violates_bredt_or_strain(mol, allow_benzyne=False):
    """正向全局布雷特规则（反布雷特桥头双键）与极端环张力守卫：
    - 拦截中小桥环（max ring <= 7）桥头碳上的非芳香环内双键（如降冰片-1-烯、1-金刚烯、双环[2.2.2]辛-1-烯）
    - 拦截多面体笼状顶点（属于 >= 3 个 <= 6 元环）上的非芳香环内双键（如立方烯、C10H5BrO2 双高立方烷烯酮）
    - 拦截两个 <= 4 元环共享边上的双键
    - 非显式苯炔/aryne 模板下拦截 <= 7 元环内三键
    - 严格放行所有芳香环、环外羰基 C=O、环外双键、普通并环烯烃（Δ9,10-八氢萘/Robinson烯酮）、降冰片-2-烯、α-蒎烯与大环桥头烯
    """
    if mol is None or mol.GetNumAtoms() < 4:
        return False
    try:
        Chem.FastFindRings(mol)
        ri = mol.GetRingInfo()
        if ri.NumRings() < 1:
            return False
        bond_rings = ri.BondRings()
        # 1. 小/中环内三键（仅显式苯炔/aryne 模板放行）
        if not allow_benzyne:
            for b in mol.GetBonds():
                if b.GetBondType() == Chem.BondType.TRIPLE and b.IsInRing():
                    bidx = b.GetIdx()
                    if any(len(br) <= 7 for br in bond_rings if bidx in br):
                        return True
        symm_rings = [set(r) for r in Chem.GetSymmSSSR(mol)]
        # 2. 中小桥环桥头原子（两环共享 >= 3 个原子且 max(len) <= 7，并在两环并集内环度 >= 3）
        bad_bridgeheads = set()
        if len(symm_rings) >= 2:
            for i in range(len(symm_rings)):
                r1 = symm_rings[i]
                if len(r1) > 7:
                    continue
                for j in range(i + 1, len(symm_rings)):
                    r2 = symm_rings[j]
                    if len(r2) > 7:
                        continue
                    shared = r1 & r2
                    if len(shared) < 3:
                        continue
                    union = r1 | r2
                    for aidx in shared:
                        atom = mol.GetAtomWithIdx(aidx)
                        if atom.GetIsAromatic():
                            continue
                        rdeg = sum(1 for nb in atom.GetNeighbors() if nb.GetIdx() in union)
                        if rdeg >= 3:
                            bad_bridgeheads.add(aidx)
        # 3. 多面体笼状顶点（属于 >= 3 个 <= 6 元环的非芳香原子）
        cage_vertices = set()
        small_rings = [r for r in symm_rings if len(r) <= 6]
        if len(small_rings) >= 3:
            for atom in mol.GetAtoms():
                if atom.GetIsAromatic():
                    continue
                aidx = atom.GetIdx()
                if sum(1 for r in small_rings if aidx in r) >= 3:
                    cage_vertices.add(aidx)
        # 4. 检查所有非芳香环内双键
        for b in mol.GetBonds():
            if b.GetBondType() != Chem.BondType.DOUBLE or b.GetIsAromatic() or not b.IsInRing():
                continue
            u, v = b.GetBeginAtomIdx(), b.GetEndAtomIdx()
            if u in bad_bridgeheads or v in bad_bridgeheads:
                return True
            if u in cage_vertices or v in cage_vertices:
                return True
            bidx = b.GetIdx()
            if sum(1 for br in bond_rings if bidx in br and len(br) <= 4) >= 2:
                return True
    except Exception:
        return False
    return False


def _pick_best_regio_product(prod_sets, ref_mol, regio_spec, co_reagents, invalid_sets, specs=(), sub_coeff=1.0, is_cyclization=False, allowed_rings=(3, 4, 5, 6, 7), check_polymer=None, allow_benzyne=False):
    best_score = -1e9
    best_pmap = None
    best_ring = 0
    seen_cans = set()
    for pset in prod_sets:
        if not pset or pset[0] is None:
            continue
        ring_sz = 0
        if is_cyclization:
            ok_ring, ring_sz = _ring_formation_valid(ref_mol, pset, allowed_rings)
            if not ok_ring:
                continue
        raw_p = _safe_sanitize_product(pset[0])
        if raw_p is None:
            continue
        if _violates_bredt_or_strain(raw_p, allow_benzyne=allow_benzyne):
            continue
        sc = _score_regio_pset(raw_p, ref_mol, regio_spec)
        if specs:
            pmap = _reattach_spectators(pset, specs, co_reagents, sub_coeff=sub_coeff)
        else:
            pmap = canonicalize_product_mols(pset, co_reagents, sub_coeff=sub_coeff)
        if not pmap or set(pmap.keys()) in invalid_sets:
            continue
        if check_polymer is not None and check_polymer(pmap):
            continue
        sig = tuple(sorted(pmap.keys()))
        if sig in seen_cans and sc <= best_score:
            continue
        seen_cans.add(sig)
        if sc > best_score:
            best_score = sc
            best_pmap = pmap
            best_ring = ring_sz
    return best_pmap, best_ring


def _atom_counts_for_balance(smiles):
    m = Chem.MolFromSmiles(smiles)
    if m is None:
        return None
    c = Counter()
    charge = 0
    for a in m.GetAtoms():
        c[a.GetSymbol()] += 1
        c["H"] += a.GetTotalNumHs()
        charge += a.GetFormalCharge()
    c["charge"] = charge
    return c


def _check_exact_balance(react_map, prod_map):
    diff = Counter()
    for s, k in react_map.items():
        ac = _atom_counts_for_balance(s)
        if ac is None:
            return False
        for el, cnt in ac.items():
            diff[el] += cnt * k
    for s, k in prod_map.items():
        ac = _atom_counts_for_balance(s)
        if ac is None:
            return False
        for el, cnt in ac.items():
            diff[el] -= cnt * k
    return all(abs(v) < 1e-7 for v in diff.values())


def _safe_sanitize_product(m):
    """安全清洗 RDKit RunReactants 产物：修复手性中心发生 sp3->sp2 杂化变化（如仲醇氧化成酮、消除成烯）
    时残留显式 H 与手性标签导致假性超价 Sanitize 失败的问题，同时完整保留未反应手性中心构型。"""
    if m is None:
        return None
    m2 = Chem.Mol(m)
    try:
        Chem.SanitizeMol(m2)
        return m2
    except Exception:
        pass
    m2 = Chem.Mol(m)
    fixed = False
    for atom in m2.GetAtoms():
        if atom.GetSymbol() == "C" and atom.GetFormalCharge() == 0 and atom.GetNumExplicitHs() > 0:
            bond_order_sum = sum(b.GetBondTypeAsDouble() for b in atom.GetBonds())
            if bond_order_sum + atom.GetNumExplicitHs() > 4.0:
                atom.SetNumExplicitHs(max(0, int(round(4.0 - bond_order_sum))))
                atom.SetNoImplicit(False)
                atom.SetChiralTag(Chem.rdchem.ChiralType.CHI_UNSPECIFIED)
                fixed = True
    if not fixed:
        return None
    try:
        Chem.SanitizeMol(m2)
        Chem.AssignStereochemistry(m2, cleanIt=True, force=True)
        return m2
    except Exception:
        return None


def canonicalize_product_mols(prod_tuple, co_reagents, sub_coeff=1.0):
    """合法化 RDKit 产物元组；仅当 sub_coeff == 1.0 且产物孤立单电荷时尝试配对共试剂反离子"""
    cation = None
    anion = None
    for cr in co_reagents:
        if "[Na+]" in cr:
            cation = "[Na+]"
        elif "[K+]" in cr and cation is None:
            cation = "[K+]"
        elif "[Li+]" in cr and cation is None:
            cation = "[Li+]"
        if cr == "Cl" or "[Cl-]" in cr:
            anion = "[Cl-]"
        elif (cr == "Br" or "[Br-]" in cr) and anion is None:
            anion = "[Br-]"
        elif (cr == "I" or "[I-]" in cr) and anion is None:
            anion = "[I-]"

    out = {}
    for m in prod_tuple:
        if m is None:
            continue
        try:
            m2 = _safe_sanitize_product(m)
            if m2 is None:
                return None
            if m2.GetNumHeavyAtoms() == 0 or m2.GetNumHeavyAtoms() > 80:
                continue
            can = Chem.MolToSmiles(m2, canonical=True)
            net_charge = sum(a.GetFormalCharge() for a in m2.GetAtoms())
            if sub_coeff == 1.0 and "." not in can:
                if net_charge == -1 and cation:
                    salt_mol = Chem.MolFromSmiles(f"{can}.{cation}")
                    if salt_mol is not None:
                        can = Chem.MolToSmiles(salt_mol, canonical=True)
                elif net_charge == 1 and anion:
                    salt_mol = Chem.MolFromSmiles(f"{can}.{anion}")
                    if salt_mol is not None:
                        can = Chem.MolToSmiles(salt_mol, canonical=True)
            out[_to_db_key(can)] = out.get(_to_db_key(can), 0.0) + float(sub_coeff)
        except Exception:
            return None
    return out if out else None


_SPECTATOR_IONS = {
    "[Na+]", "[K+]", "[Li+]", "[Cs+]", "[NH4+]", "[Mg+2]", "[Ca+2]",
    "[Cl-]", "[Br-]", "[I-]", "[F-]", "F[B-](F)(F)F", "[O-][Cl+3]([O-])([O-])[O-]",
}

_CATALYST_HINT_ZH = {
    "acid:general": "强酸催化剂（如 H2SO4 / HCl / TsOH / TfOH）",
    "acid:strong": "强酸催化剂（如 H2SO4 / HCl / TsOH）",
    "acid:fischer_esterification": "酯化/缩醛酸催化剂（如浓 H2SO4 / TsOH / HCl）",
    "acid:acylation": "酰化酸催化剂（如 H2SO4 / H3PO4 / TfOH）",
    "acid:nitration": "混酸催化剂（浓 H2SO4）",
    "acid:dehydration": "脱水酸催化剂（如浓 H2SO4 / H3PO4 / P4O10）",
    "acid:substitution": "酸催化剂（如 H2SO4 / H3PO4 / TsOH）",
    "acid:hydration": "水合酸催化剂（如稀 H2SO4 / H3PO4）",
    "acid:hydrolysis": "水解酸催化剂（如 HCl / H2SO4 / TFA）",
    "acid:thioacetal": "强酸或 Lewis 酸催化剂（如 BF3·OEt2 / TfOH / HCl）",
    "base:strong": "强碱（如 NaOH / KOH / NaOEt / NaH / KOtBu）",
    "base:non_nucleophilic": "非亲核强碱（如 LDA / NaH / KOtBu / DBU / t-BuLi）",
    "base:mild": "弱碱/缚酸剂（如 Et3N / 吡啶 / 咪唑 / K2CO3 / NaHCO3）",
    "cat:pd_cross": "钯催化剂（如 Pd(PPh3)4 / Pd(OAc)2 / PdCl2 / Pd/C）",
    "cat:pd": "加氢催化剂（如 Pd/C 或 Raney Ni）",
    "cat:raney_ni": "Raney Ni 或 Pd/C 催化剂",
    "Pd/C": "Pd/C 催化剂",
    "Lindlar": "Lindlar 顺式半加氢催化剂",
    "FeBr3": "铁盐催化剂（FeBr3 / FeCl3）",
    "cat:lewis_fc": "Lewis 酸催化剂（如 AlCl3 / FeCl3 / BF3 / ZnCl2）",
    "cat:hv": "光化学光照（光化学反应灯 hν）",
    "cat:uv": "紫外光照（UV 灯 hν）",
    "cat:uv_strict": "深紫外光照（UVC 灯）",
    "cat:radical": "自由基引发剂或光照（AIBN / BPO / 光化学灯）",
    "cat:carbene": "卡宾催化剂或光照（Cu / CuCl / Pd(OAc)2 / hν）",
    "CuCl": "亚铜催化剂（CuCl）",
}


def _split_spectator_ions(mol):
    """将含旁观者无机反离子的有机盐拆分为 (organic_frag_mol, spectator_smiles_tuple)。
    仅当恰好存在 1 个含碳有机核心片段且其余片段全为常见无机反离子时才拆盐，保证化学安全。"""
    if mol is None:
        return None, ()
    try:
        frags = Chem.GetMolFrags(mol, asMols=True, sanitizeFrags=True)
    except Exception:
        return None, ()
    if len(frags) < 2:
        return None, ()
    organic_frags = []
    spectators = []
    for f in frags:
        has_c = any(a.GetSymbol() == "C" for a in f.GetAtoms())
        if has_c:
            organic_frags.append(f)
        else:
            can_f = Chem.MolToSmiles(f, canonical=True)
            if can_f not in _SPECTATOR_IONS:
                return None, ()
            spectators.append(can_f)
    if len(organic_frags) != 1 or not spectators:
        return None, ()
    return organic_frags[0], tuple(spectators)


def _reattach_spectators(pset, spectators, co_reagents, sub_coeff=1.0):
    """将旁观者抗衡离子安全挂回产物片段；若反应同时由共试剂新增了 +/-1 电荷（如二元酯分步皂化），
    自动配对共试剂反离子后再挂回原有旁观者离子，严格保持电荷与原子守恒。"""
    if not spectators:
        return canonicalize_product_mols(pset, co_reagents, sub_coeff=sub_coeff)
    spec_charge = 0
    for sp in spectators:
        sm = Chem.MolFromSmiles(sp)
        if sm is None:
            return None
        spec_charge += sum(a.GetFormalCharge() for a in sm.GetAtoms())

    co_cation = None
    co_anion = None
    for cr in co_reagents:
        if "[Na+]" in cr:
            co_cation = "[Na+]"
        elif "[K+]" in cr and co_cation is None:
            co_cation = "[K+]"
        elif "[Li+]" in cr and co_cation is None:
            co_cation = "[Li+]"
        if cr == "Cl" or "[Cl-]" in cr:
            co_anion = "[Cl-]"
        elif (cr == "Br" or "[Br-]" in cr) and co_anion is None:
            co_anion = "[Br-]"
        elif (cr == "I" or "[I-]" in cr) and co_anion is None:
            co_anion = "[I-]"

    out = {}
    attached = False
    for m in pset:
        if m is None:
            continue
        try:
            m2 = _safe_sanitize_product(m)
            if m2 is None:
                return None
            if m2.GetNumHeavyAtoms() == 0 or m2.GetNumHeavyAtoms() > 80:
                continue
            can = Chem.MolToSmiles(m2, canonical=True)
            net_charge = sum(a.GetFormalCharge() for a in m2.GetAtoms())
            if not attached and net_charge != 0:
                extra_ions = list(spectators)
                delta = net_charge + spec_charge
                if delta == -1 and co_cation:
                    extra_ions.append(co_cation)
                    delta = 0
                elif delta == 1 and co_anion:
                    extra_ions.append(co_anion)
                    delta = 0
                if delta == 0:
                    salt_mol = Chem.MolFromSmiles(f"{can}.{'.'.join(extra_ions)}")
                    if salt_mol is None:
                        return None
                    Chem.SanitizeMol(salt_mol)
                    can = Chem.MolToSmiles(salt_mol, canonical=True)
                    attached = True
            out[_to_db_key(can)] = out.get(_to_db_key(can), 0.0) + float(sub_coeff)
        except Exception:
            return None
    if not attached:
        return None
    return out if out else None


def _ring_formation_valid(parent_mol, prod_tuple, allowed_rings):
    """校验分子内关环产物的新增环尺寸是否在允许集合内（如 5/6 元环优先，杜绝不合理跨桥张力环）。"""
    if not prod_tuple or parent_mol is None:
        return False, 0
    # 分子内关环必须是单分子成环（不能拆成两个含碳小分子，允许附带无碳无机副产物）
    organic_prods = []
    for pm in prod_tuple:
        if pm is None:
            continue
        try:
            pm2 = _safe_sanitize_product(pm)
            if pm2 is None:
                return False, 0
            if any(a.GetSymbol() == "C" for a in pm2.GetAtoms()):
                organic_prods.append(pm2)
        except Exception:
            return False, 0
    if len(organic_prods) != 1:
        return False, 0
    pm = organic_prods[0]
    parent_rings = Counter(len(r) for r in parent_mol.GetRingInfo().AtomRings())
    prod_rings = Counter(len(r) for r in pm.GetRingInfo().AtomRings())
    new_ring_sizes = []
    for sz, cnt in prod_rings.items():
        diff = cnt - parent_rings.get(sz, 0)
        if diff > 0:
            new_ring_sizes.extend([sz] * diff)
    if not new_ring_sizes:
        return False, 0
    for sz in new_ring_sizes:
        if sz not in allowed_rings:
            return False, 0
    best_sz = min(new_ring_sizes, key=lambda s: (0 if s in (5, 6) else 1, abs(s - 5.5)))
    return True, best_sz


def _score_candidate(tpl, react_map, prod_map, used_spectator=False, new_ring_size=0):
    """化学选择性与动力学/热力学综合排序分（越高越优先）：
    - 避免模板顺序导致的误拦截，确保酸碱/淬灭 > 高活性酰氯/选择性N-酰化/5-6元关环 > 常规反应。"""
    name = tpl["name"]
    score = float(tpl.get("priority", 0))

    # 1. 强反应性淬灭 / 瞬间酸碱中和（防止未保护活性氢体系绕过淬灭直接合成）
    if "遇水质子淬灭" in name or "醇类" in name and "淬灭" in name:
        score += 950.0
    elif "遇水质子化淬灭" in name or "酸化淬灭" in name or "酸化游离" in name or "碱化游离" in name:
        score += 420.0
    elif "酰氯" in name and ("氨解" in name or "酰胺" in name or "醇解" in name or "酯" in name):
        score += 360.0
    elif "选择性 N-乙酰化" in name or "磺酰胺" in name:
        score += 340.0
    elif "Ziegler-Hafner" in name or "Fischer 吲哚" in name or "Paal-Knorr" in name or "香豆素" in name:
        score += 300.0
    elif "Michael" in name or "1,4-" in name or "共轭加成" in name:
        score += 275.0
    elif tpl.get("cyclization"):
        score += 290.0
        if new_ring_size in (5, 6):
            score += 45.0
        elif new_ring_size in (3, 7):
            score += 10.0
    elif "烯烃催化加氢" in name or "炔烃" in name and "加氢" in name or "硝基催化加氢" in name:
        score += 245.0
    elif "脱保护" in name or "保护" in name:
        score += 240.0
    elif "格氏" in name or "有机锂" in name or "Wittig" in name or "偶联" in name:
        score += 220.0
    elif "卡宾" in name or "苯炔" in name or "重排" in name or "Diels-Alder" in name:
        score += 210.0
    else:
        score += 120.0

    # 催化专一模板优先于无催化泛化模板；底物配对数越多越专一
    if tpl.get("catalyst"):
        score += 12.0
    score += min(len(react_map), 4) * 8.0
    # 反应速率与放热倾向微调
    score += min(max(tpl.get("base_rate", 0.05), 0.0), 0.3) * 60.0
    # 若使用了拆盐旁观者模式，略低于原生 salt_ok 专项模板
    if used_spectator:
        score -= 15.0
    # 保持原有靠前模板在同分时的稳定顺序
    score -= tpl.get("idx", 0) * 1e-4
    return score


def _finalize_candidate_raw(tpl, react_map, pmap):
    tname = tpl["name"]
    allow_benzyne = ("苯炔" in tname) or ("aryne" in tname.lower())
    for psmi in pmap.keys():
        if psmi in react_map:
            continue
        pm = Chem.MolFromSmiles(psmi)
        if pm is not None and _violates_bredt_or_strain(pm, allow_benzyne=allow_benzyne):
            return None
    full_prod = dict(pmap)
    for bk, bv in tpl["byproducts"].items():
        full_prod[bk] = full_prod.get(bk, 0.0) + bv
    if not _check_exact_balance(react_map, full_prod):
        return None
    return {
        "tpl": tpl,
        "react_map": react_map,
        "prod_map": full_prod,
    }


def _finalize_candidate(tpl, react_map, pmap):
    raw = _finalize_candidate_raw(tpl, react_map, pmap)
    if raw is None:
        return None
    return build_prediction_response(raw["tpl"], raw["react_map"], raw["prod_map"])


_FULVENE_CORE_PAT = Chem.MolFromSmarts("[#6]=[C]1[#6]=[#6][#6]=[#6]1")
_ACTIVATED_DIENOPHILE_PAT = Chem.MolFromSmarts("[C]=[C]-[$([C]=O),$(C#N),$([N+](=O)[O-]),$(S(=O)=O)]")
_ACTIVATED_ALKYNE_PAT = Chem.MolFromSmarts("[C]#[C]-[$([C]=O),$(C#N),$([N+](=O)[O-]),$(S(=O)=O)]")
_ENAMINE_PAT = Chem.MolFromSmarts("[#7;X3][C]=[C]")


def _is_activated_dienophile(mol):
    return ((_ACTIVATED_DIENOPHILE_PAT is not None and mol.HasSubstructMatch(_ACTIVATED_DIENOPHILE_PAT))
            or (_ACTIVATED_ALKYNE_PAT is not None and mol.HasSubstructMatch(_ACTIVATED_ALKYNE_PAT)))


def _diels_alder_pair_allowed(tpl, o1, m1, o2, m2):
    """Diels-Alder 防失控聚合与真实电子效应守卫：
    - 禁止富烯/多烯胺中间体（如 Ziegler-Hafner 中间体）发生不真实的自聚或与环戊二烯交联聚合成 C22/C44/C66 巨分子；
    - 自二聚 (o1 == o2) 仅限简单小分子纯烃共轭二烯（heavy <= 7，如环戊二烯/丁二烯/异戊二烯/1,3-环己二烯）；
    - 低温/室温 Diels-Alder (min_temp_k < 320 K) 交叉加成需缺电子吸电子基活化亲双烯体（含活化烯烃与活化炔烃如 DMAD）；
    - 全局限制单次加成产物重原子数 <= 26，杜绝链式无限聚合。
    """
    name = tpl["name"]
    if "Diels-Alder" not in name or "苯炔" in name:
        return True
    if _FULVENE_CORE_PAT is not None and (m1.HasSubstructMatch(_FULVENE_CORE_PAT) or m2.HasSubstructMatch(_FULVENE_CORE_PAT)):
        return False
    h1, h2 = m1.GetNumHeavyAtoms(), m2.GetNumHeavyAtoms()
    if h1 >= 18 or h2 >= 18 or (h1 + h2) > 26:
        return False
    if o1 == o2:
        # 仅允许简单小分子纯烃二烯自二聚（如环戊二烯 -> DCPD），绝不允许二聚体或杂原子多烯继续滚雪球自聚
        if h1 > 7:
            return False
        if any(a.GetAtomicNum() != 6 for a in m1.GetAtoms()):
            return False
        return True
    if _ENAMINE_PAT is not None and (m1.HasSubstructMatch(_ENAMINE_PAT) or m2.HasSubstructMatch(_ENAMINE_PAT)):
        return False
    if tpl["min_temp_k"] < 320.0:
        # 室温/低温交叉 Diels-Alder 要求亲双烯体含吸电子活化基团（烯烃或炔烃）
        if not _is_activated_dienophile(m2):
            return False
    else:
        # 高温交叉 Diels-Alder：非活化亲双烯体仅限简单单体烯烃（重原子 <= 8、非双环/多环加成物、非双烯二聚体），防止 DCPD/丁二烯滚雪球三聚四聚
        if not _is_activated_dienophile(m2):
            if h2 > 8 or rdMolDescriptors.CalcNumRings(m2) >= 2:
                return False
            non_arom_dbl = sum(
                1 for b in m2.GetBonds()
                if b.GetBondType() == Chem.BondType.DOUBLE
                and not b.GetIsAromatic()
                and b.GetBeginAtom().GetAtomicNum() == 6
                and b.GetEndAtom().GetAtomicNum() == 6
            )
            if non_arom_dbl >= 2:
                return False
    return True


def _is_runaway_polymer_product(m1, m2, pmap, allow_self_same=False):
    """全局防逐步聚合失控护栏：阻断二元醇+二元酸/氨基酸/多官能团单体无限缩聚成 >34 重原子巨分子链。"""
    h1, h2 = m1.GetNumHeavyAtoms(), m2.GetNumHeavyAtoms()
    max_in = max(h1, h2)
    for smi in pmap:
        if "." in smi:
            continue
        pm = Chem.MolFromSmiles(smi)
        if pm is None:
            continue
        ph = pm.GetNumHeavyAtoms()
        if ph > 34:
            return True
        if not allow_self_same and max_in >= 20 and ph >= max_in + 8:
            return True
    return False


def predict_reactions_ranked(reactants_raw, catalysts_raw, temp_k, has_water, max_results=4, only_tpls=None):
    """收集所有满足严格原子/电荷守恒的候选反应，支持旁观者反离子自动托管与分子内关环门控，
    按化学选择性评分返回去重后的 Top-K 候选列表。only_tpls 可限定定向模板快速校验。"""
    present_set = set(reactants_raw)
    cat_set = set(catalysts_raw)
    for c_raw in catalysts_raw:
        if not c_raw or ":" in c_raw or " " in c_raw:
            continue
        cm = Chem.MolFromSmiles(c_raw)
        if cm is not None:
            cat_set.add(Chem.MolToSmiles(cm, canonical=True))

    mols = []
    can_to_orig = {}
    spectator_cache = {}
    present_elements = set()
    for orig in reactants_raw:
        m = Chem.MolFromSmiles(orig)
        if m is None:
            continue
        can = Chem.MolToSmiles(m, canonical=True)
        can_to_orig[can] = orig
        mols.append((orig, can, m))
        for _a in m.GetAtoms():
            _sym = _a.GetSymbol()
            if _sym != "H":
                present_elements.add(_sym)
        if "." in orig:
            org_frag, specs = _split_spectator_ions(m)
            if org_frag is not None and specs:
                spectator_cache[orig] = (org_frag, Chem.MolToSmiles(org_frag, canonical=True), specs)

    present_all = present_set | set(can_to_orig.keys())

    scored_candidates = []
    seen_signatures = {}

    def _record(tpl, react_map, pmap, used_spectator=False, new_ring_size=0):
        raw = _finalize_candidate_raw(tpl, react_map, pmap)
        if raw is None:
            return False
        sig = (
            tuple(sorted((k, round(v, 4)) for k, v in raw["react_map"].items())),
            tuple(sorted((k, round(v, 4)) for k, v in raw["prod_map"].items())),
        )
        sc = _score_candidate(tpl, raw["react_map"], raw["prod_map"], used_spectator=used_spectator, new_ring_size=new_ring_size)
        prev = seen_signatures.get(sig)
        if prev is None or sc > prev[0]:
            seen_signatures[sig] = (sc, raw)
        return True

    tpl_iter = TEMPLATES if only_tpls is None else [TEMPLATES_BY_IDX[i] for i in only_tpls if i in TEMPLATES_BY_IDX]
    for tpl in tpl_iter:
        if temp_k + 1e-4 < tpl["min_temp_k"] or temp_k - 1e-4 > tpl["max_temp_k"]:
            continue
        if has_water and tpl["water_sensitive"]:
            continue
        if tpl["co_elements"] and not tpl["co_elements"].issubset(present_elements):
            continue
        if not catalyst_satisfied(tpl["catalyst"], present_all, cat_set, has_water=has_water):
            continue

        co_ok = True
        resolved_co = {}
        for cr_sm, cr_can, coeff in tpl["co_reagents_canon"]:
            if cr_sm in present_set:
                resolved_co[cr_sm] = coeff
            elif cr_can in can_to_orig:
                resolved_co[can_to_orig[cr_can]] = coeff
            else:
                co_ok = False
                break
        if not co_ok:
            continue

        n_req = tpl["n_reactants"]
        rxn = tpl["rxn"]
        sub_coeff = tpl["sub_coeff"]
        prod_coeff = tpl["prod_coeff"]
        salt_ok = tpl["salt_ok"]
        is_cyclization = tpl["cyclization"]
        allowed_rings = tpl["allowed_rings"]

        # 构造待匹配有机底物列表：(orig_smiles, match_can, match_mol, spectator_tuple)
        organic_items = []
        for orig, can, m in mols:
            if not any(a.GetSymbol() == "C" for a in m.GetAtoms()):
                continue
            if salt_ok or "." not in orig:
                organic_items.append((orig, can, m, ()))
            elif orig in spectator_cache and sub_coeff == 1.0 and prod_coeff == 1.0:
                org_frag, org_can, specs = spectator_cache[orig]
                organic_items.append((orig, org_can, org_frag, specs))

        if not organic_items:
            continue

        eas_kind = EAS_TEMPLATE_KINDS.get(tpl["name"])
        regio_spec = tpl.get("regio")
        if n_req == 1:
            for orig, mcan, mm, specs in organic_items:
                if orig in resolved_co:
                    continue
                try:
                    prod_sets = rxn.RunReactants((mm,))
                except Exception:
                    continue
                if not prod_sets:
                    continue
                if eas_kind:
                    pmap = _pick_best_eas_product(mm, prod_sets, eas_kind, temp_k, tpl["co_reagents"], mcan, specs=specs, sub_coeff=prod_coeff)
                    if not pmap:
                        continue
                    react_map = {orig: sub_coeff}
                    for k, v in resolved_co.items():
                        react_map[k] = react_map.get(k, 0.0) + v
                    _record(tpl, react_map, pmap, used_spectator=bool(specs))
                    continue
                if regio_spec is not None:
                    allow_bz = ("苯炔" in tpl["name"]) or ("aryne" in tpl["name"].lower())
                    pmap, ring_sz = _pick_best_regio_product(
                        prod_sets, mm, regio_spec, tpl["co_reagents"],
                        [{orig}, {mcan}], specs=specs, sub_coeff=prod_coeff,
                        is_cyclization=is_cyclization, allowed_rings=allowed_rings,
                        allow_benzyne=allow_bz,
                    )
                    if not pmap:
                        continue
                    react_map = {orig: sub_coeff}
                    for k, v in resolved_co.items():
                        react_map[k] = react_map.get(k, 0.0) + v
                    _record(tpl, react_map, pmap, used_spectator=bool(specs), new_ring_size=ring_sz)
                    continue
                found_for_this_tpl = False
                if tpl.get("cis_diacid_only"):
                    # 排除明确反式构型的富马酸类 (E-烯二酸无法直接分子内脱水成环酐)
                    try:
                        _cis_ok = True
                        for _b in mm.GetBonds():
                            if _b.GetBondType() == Chem.BondType.DOUBLE and not _b.IsInRing():
                                if _b.GetStereo() == Chem.BondStereo.STEREOE:
                                    _cis_ok = False
                                    break
                        if not _cis_ok:
                            continue
                    except Exception:
                        pass
                for pset in prod_sets:
                    ring_sz = 0
                    if is_cyclization:
                        ok_ring, ring_sz = _ring_formation_valid(mm, pset, allowed_rings)
                        if not ok_ring:
                            continue
                    if specs:
                        pmap = _reattach_spectators(pset, specs, tpl["co_reagents"], sub_coeff=prod_coeff)
                    else:
                        pmap = canonicalize_product_mols(pset, tpl["co_reagents"], sub_coeff=prod_coeff)
                    if not pmap or set(pmap.keys()) == {orig} or set(pmap.keys()) == {mcan}:
                        continue
                    react_map = {orig: sub_coeff}
                    for k, v in resolved_co.items():
                        react_map[k] = react_map.get(k, 0.0) + v
                    if _record(tpl, react_map, pmap, used_spectator=bool(specs), new_ring_size=ring_sz):
                        found_for_this_tpl = True
                        break
                if found_for_this_tpl:
                    continue

        elif n_req == 2:
            allow_self = tpl["allow_self"]
            pairs = []
            for i in range(len(organic_items)):
                for j in range(len(organic_items)):
                    if i == j and not allow_self:
                        continue
                    pairs.append((organic_items[i], organic_items[j]))
            for (o1, c1, m1, sp1), (o2, c2, m2, sp2) in pairs:
                if o1 in resolved_co or o2 in resolved_co:
                    continue
                if tpl.get("same_reactant_only") and c1 != c2:
                    continue
                # 防止双旁观者反离子同时拆盐造成反离子归属歧义
                if sp1 and sp2:
                    continue
                if not _diels_alder_pair_allowed(tpl, o1, m1, o2, m2):
                    continue
                combined_specs = sp1 if sp1 else sp2
                try:
                    prod_sets = rxn.RunReactants((m1, m2))
                except Exception:
                    continue
                if not prod_sets:
                    continue
                if eas_kind:
                    pmap = _pick_best_eas_product(m1, prod_sets, eas_kind, temp_k, tpl["co_reagents"], c1, specs=combined_specs, sub_coeff=prod_coeff)
                    if not pmap:
                        continue
                    react_map = {}
                    react_map[o1] = react_map.get(o1, 0.0) + sub_coeff
                    react_map[o2] = react_map.get(o2, 0.0) + sub_coeff
                    for k, v in resolved_co.items():
                        react_map[k] = react_map.get(k, 0.0) + v
                    _record(tpl, react_map, pmap, used_spectator=bool(combined_specs))
                    continue
                if regio_spec is not None:
                    # 对双分子模板（如环氧化物+醇/碳负离子），根据反应物模板含环氧化物的是 m1 还是 m2 自动选择溯源分子
                    ref_mol = m1 if m1.HasSubstructMatch(Chem.MolFromSmarts("[CX4]1[CX4][OX2]1")) else m2
                    allow_bz2 = ("苯炔" in tpl["name"]) or ("aryne" in tpl["name"].lower())
                    pmap, _ = _pick_best_regio_product(
                        prod_sets, ref_mol, regio_spec, tpl["co_reagents"],
                        [{o1, o2}, {c1, c2}], specs=combined_specs, sub_coeff=prod_coeff,
                        check_polymer=lambda pm: _is_runaway_polymer_product(m1, m2, pm, allow_self_same=(o1 == o2)),
                        allow_benzyne=allow_bz2,
                    )
                    if not pmap:
                        continue
                    react_map = {}
                    react_map[o1] = react_map.get(o1, 0.0) + sub_coeff
                    react_map[o2] = react_map.get(o2, 0.0) + sub_coeff
                    for k, v in resolved_co.items():
                        react_map[k] = react_map.get(k, 0.0) + v
                    _record(tpl, react_map, pmap, used_spectator=bool(combined_specs))
                    continue
                for pset in prod_sets:
                    if combined_specs:
                        pmap = _reattach_spectators(pset, combined_specs, tpl["co_reagents"], sub_coeff=prod_coeff)
                    else:
                        pmap = canonicalize_product_mols(pset, tpl["co_reagents"], sub_coeff=prod_coeff)
                    if not pmap or set(pmap.keys()) == {o1, o2} or set(pmap.keys()) == {c1, c2}:
                        continue
                    if _is_runaway_polymer_product(m1, m2, pmap, allow_self_same=(o1 == o2)):
                        continue
                    react_map = {}
                    react_map[o1] = react_map.get(o1, 0.0) + sub_coeff
                    react_map[o2] = react_map.get(o2, 0.0) + sub_coeff
                    for k, v in resolved_co.items():
                        react_map[k] = react_map.get(k, 0.0) + v
                    if _record(tpl, react_map, pmap, used_spectator=bool(combined_specs)):
                        break

    if not seen_signatures:
        return []

    ranked = sorted(seen_signatures.values(), key=lambda x: x[0], reverse=True)
    return [item[1] for item in ranked[:max_results]]


def predict_reaction(reactants_raw, catalysts_raw, temp_k, has_water, max_results=4):
    ranked = predict_reactions_ranked(reactants_raw, catalysts_raw, temp_k, has_water, max_results=max_results)
    if not ranked:
        return {"matched": False, "candidates": []}
    responses = [build_prediction_response(r["tpl"], r["react_map"], r["prod_map"]) for r in ranked]
    best = dict(responses[0])
    best["candidates"] = [
        {
            "reaction": resp["reaction"],
            "compounds": resp["compounds"],
        }
        for resp in responses
    ]
    return best


def diagnose_near_misses(reactants_raw, catalysts_raw, temp_k, has_water, max_hints=3):
    """近命中实验诊断：当精确匹配未命中时，放宽温度 / 水分 / 催化剂单个条件扫描模板，
    告诉玩家为什么当前条件没反应（如缺催化剂、温度偏低/偏高、含水敏感、底物仍为盐态）。"""
    present_set = set(reactants_raw)
    cat_set = set(catalysts_raw)
    for c_raw in catalysts_raw:
        if not c_raw or ":" in c_raw or " " in c_raw:
            continue
        cm = Chem.MolFromSmiles(c_raw)
        if cm is not None:
            cat_set.add(Chem.MolToSmiles(cm, canonical=True))
    mols = []
    can_to_orig = {}
    spectator_cache = {}
    has_salt_species = False
    for orig in reactants_raw:
        m = Chem.MolFromSmiles(orig)
        if m is None:
            continue
        can = Chem.MolToSmiles(m, canonical=True)
        can_to_orig[can] = orig
        mols.append((orig, can, m))
        if "." in orig and any(a.GetSymbol() == "C" for a in m.GetAtoms()):
            has_salt_species = True
            org_frag, specs = _split_spectator_ions(m)
            if org_frag is not None and specs:
                spectator_cache[orig] = (org_frag, Chem.MolToSmiles(org_frag, canonical=True), specs)

    present_all = present_set | set(can_to_orig.keys())
    hints = []
    seen_names = set()

    # 若体系存在质子化胺盐（如苯胺盐酸盐），优先给出碱化游离提示
    if any("[NH3+]" in s or "[NH2+]" in s or "[nH+]" in s for s in present_set):
        hints.append({
            "reaction_name": "胺盐游离化提示",
            "reasons": ["底物处于质子化胺盐态"],
            "summary": "「胺盐游离化」：底物为质子化胺盐，需先加 NaHCO3 / NaOH 碱化游离后再进行酰化或烷基化",
        })

    ordered_templates = sorted(TEMPLATES, key=lambda t: (-t.get("priority", 0), t.get("idx", 0)))
    for tpl in ordered_templates:
        if len(hints) >= max_hints:
            break
        # 必须先把共试剂满足，否则不算近命中
        co_ok = True
        resolved_co = {}
        for cr_sm, coeff in tpl["co_reagents"].items():
            cr_mol = Chem.MolFromSmiles(cr_sm)
            cr_can = Chem.MolToSmiles(cr_mol, canonical=True) if cr_mol else cr_sm
            if cr_sm in present_set:
                resolved_co[cr_sm] = coeff
            elif cr_can in can_to_orig:
                resolved_co[can_to_orig[cr_can]] = coeff
            else:
                co_ok = False
                break
        if not co_ok:
            continue

        reasons = []
        if temp_k < tpl["min_temp_k"]:
            reasons.append(f"需升温至 ≥ {tpl['min_temp_k'] - 273.15:.0f}°C（当前 {temp_k - 273.15:.1f}°C）")
        elif temp_k > tpl["max_temp_k"]:
            reasons.append(f"需降温至 ≤ {tpl['max_temp_k'] - 273.15:.0f}°C（当前 {temp_k - 273.15:.1f}°C）")
        if has_water and tpl["water_sensitive"]:
            reasons.append("体系含水（该反应严格无水）")
        if tpl["catalyst"] and not catalyst_satisfied(tpl["catalyst"], present_all, cat_set):
            cat_zh = _CATALYST_HINT_ZH.get(tpl["catalyst"], tpl["catalyst"])
            reasons.append(f"缺少催化剂：{cat_zh}")

        # 仅诊断差 1~2 个条件的情况
        if not reasons or len(reasons) > 2:
            continue

        n_req = tpl["n_reactants"]
        rxn = tpl["rxn"]
        salt_ok = tpl["salt_ok"]
        organic_items = []
        for orig, can, m in mols:
            if not any(a.GetSymbol() == "C" for a in m.GetAtoms()):
                continue
            if salt_ok or "." not in orig:
                organic_items.append((orig, can, m, ()))
            elif orig in spectator_cache:
                org_frag, org_can, specs = spectator_cache[orig]
                organic_items.append((orig, org_can, org_frag, specs))
        if not organic_items:
            continue

        matched_struct = False
        if n_req == 1:
            for orig, _c, mm, _sp in organic_items:
                if orig in resolved_co:
                    continue
                try:
                    ps = rxn.RunReactants((mm,))
                    if ps:
                        if tpl["cyclization"]:
                            if any(_ring_formation_valid(mm, p, tpl["allowed_rings"])[0] for p in ps):
                                matched_struct = True
                                break
                        else:
                            matched_struct = True
                            break
                except Exception:
                    continue
        elif n_req == 2:
            for i in range(len(organic_items)):
                for j in range(len(organic_items)):
                    if i == j and not tpl["allow_self"]:
                        continue
                    o1, _c1, m1, _sp1 = organic_items[i]
                    o2, _c2, m2, _sp2 = organic_items[j]
                    if o1 in resolved_co or o2 in resolved_co:
                        continue
                    try:
                        if rxn.RunReactants((m1, m2)):
                            matched_struct = True
                            break
                    except Exception:
                        continue
                if matched_struct:
                    break

        if matched_struct and tpl["name"] not in seen_names:
            seen_names.add(tpl["name"])
            short_name = tpl["name"].replace(" (RDKit 推演)", "").replace(" / RDKit 推演)", ")")
            hints.append({
                "reaction_name": short_name,
                "reasons": reasons,
                "summary": f"「{short_name}」：" + "；".join(reasons),
            })

    if not hints and has_salt_species:
        hints.append({
            "reaction_name": "盐态游离化提示",
            "reasons": ["体系含离子盐底物"],
            "summary": "体系中含有机盐（如羧酸盐/胺盐/醇盐），若需参与后续反应可先加 HCl 酸化或加 NaOH/NaHCO3 碱化游离",
        })

    return {"ok": True, "hints": hints}


# ==================== L2 通用逆合成引擎 (CASP + 正向实测闭环) ====================
import time as _retro_time

# 常见商业/小分子无机辅料（无需在逆合成中继续拆解为有机前体）
_RETRO_TRIVIAL_CO = {
    "O", "Cl", "Br", "I", "N", "NN", "NO", "OO", "S", "II", "BrBr", "ClCl", "[H][H]", "O=O",
    "O=C=O", "[C-]#[O+]", "O=S=O", "O=S(Cl)Cl", "O=P(Cl)(Cl)Cl", "O=C(Cl)C(=O)Cl",
    "BrP(Br)Br", "ClP(Cl)Cl", "ClP(Cl)(Cl)(Cl)Cl", "BrB(Br)Br", "ClB(Cl)Cl", "IB(I)I",
    "O=S(=O)(O)O", "O=[N+]([O-])O", "O=P(O)(O)O", "O=CO", "O=C(O)C(F)(F)F",
    "O=P12OP3(=O)OP(=O)(O1)OP(=O)(O2)O3", "F[B-](F)(F)F.[H+]",
    "[Mg]", "[Zn]", "[Fe]", "[Na]", "[K]", "[Li]", "[Cu]", "[Al]",
    "[Na+].[OH-]", "[K+].[OH-]", "[Li+].[OH-]",
    "[Na+].[H-]", "[H-].[Na+]", "[H-].[K+]", "[H-].[Li+]", "[NH2-].[Na+]",
    "O=C([O-])[O-].[K+].[K+]", "O=C([O-])[O-].[Na+].[Na+]", "O=C([O-])O.[Na+]",
    "[BH4-].[Na+]", "[AlH4-].[Li+]", "[C-]#N.[Na+]", "O=N[O-].[Na+]",
    "C=[N+]=[N-]", "C[S+](C)C.[I-]", "CCOC(=O)CC(C)=O",
    "O=C1CCC(=O)O1", "O=C1OC(=O)c2ccccc12", "O=C(O)C(=O)O", "CC(=O)OC(C)=O",
    "O=C(Cl)C", "CC(=O)Cl", "CCC(=O)Cl", "C=CC=O", "NC(N)=S",
    "[Br-].[Na+]", "[Cl-].[Na+]", "[I-].[Na+]", "[N-]=[N+]=[N-].[Na+]",
    "CC(C)(C)[O-].[K+]", "CC[O-].[Na+]", "C[O-].[Na+]",
    "O=C(OO)c1cccc(Cl)c1", "O=[Cr](=O)([O-])Cl.[nH+]1ccccc1",
    "[K+].[O]=[Mn](=[O])(=[O])[O-]", "O=C1CCC(=O)N1Br", "O=C1CCC(=O)N1Cl",
    "CC(=O)[O][Hg][O]C(C)=O", "CC(C)[CH2][AlH][CH2]C(C)C",
    "[BH3-][O+]1CCCC1", "[BH3-][O+](CC)CC", "B.B", "COB(OC)OC",
    "ICI", "ClC(Cl)Cl", "BrC(Br)Br", "Cl[C]Cl", "CN(C)C=O",
    "C(=NC1CCCCC1)=NC1CCCCC1", "CC(C)(C)OC(=O)OC(=O)OC(C)(C)C",
    "CC(C)(C)[Si](C)(C)Cl", "CCCC[N+](CCCC)(CCCC)CCCC.[F-]",
    "c1ccc(P(c2ccccc2)c2ccccc2)cc1", "CCOC(=O)CP(=O)(OCC)OCC",
    "CCOP(OCC)OCC", "O=[PH](O)O", "O=C(O)CC(=O)O", "CCOC(=O)CC(=O)OCC",
    "OCCO", "SCCS", "SCCCS", "C1CCC2=NCCCN2CC1", "CO", "CCO", "C=O",
    "[Cl-].[NH4+]", "Cl[Zn]Cl", "[Br][Zn][Br]", "O=[Mn]=O", "NC(N)=O", "O=S(=O)(O)Cl",
}
_RETRO_BYPRODUCT_SMIS = {
    "O", "Cl", "Br", "I", "O=C=O", "O=S=O", "N#N", "[H][H]",
    "[Cl-].[Na+]", "[Br-].[Na+]", "[I-].[Na+]", "[Cl-].[K+]", "[Br-].[K+]", "[I-].[K+]",
    "[Cl-].[Li+]", "[Br-].[Li+]", "[I-].[Li+]",
    "[Na+].[OH-]", "[K+].[OH-]", "[Li+].[OH-]",
    "Cl[Zn]Cl", "[Br][Zn][Br]", "O=[Mn]=O",
    "O=P(c1ccccc1)(c1ccccc1)c1ccccc1", "O=P(O)(O)O", "O=P(O)(Cl)Cl", "O=P(O)O",
    "O=C([O-])[O-].[K+].[K+]", "O=C([O-])O.[Na+]",
}

# 精选逆合成规则表：每项为 dict，断键后全部前体必须经过真实 predict_reactions_ranked 正向实测闭环！
# 字段说明：
#   name, smarts, category("cc"|"cn_co"|"eas"|"fgi"|"ring"), priority,
#   extra(list of co-reagent SMILES), cats(list of catalyst tags), temp_k(float), has_water(bool),
#   two_step(optional dict: {"s2_extra": [...], "s2_cats": [...], "s2_temp_k": float, "s2_water": bool})
RETRO_RULES = [
    # ---------- 1. 酯化 / 酰化 / 酰胺化 / 内酯 ----------
    {"name": "酰氯醇解/酚解断键", "smarts": "[#6:1][C:2](=O)[O:3][#6:4]>>[#6:1][C:2](=O)Cl.[O:3][#6:4]",
     "category": "cn_co", "priority": 92, "extra": [], "cats": [], "temp_k": 313.15, "has_water": False},
    {"name": "Fischer 酸催化酯化断键", "smarts": "[#6:1][C:2](=O)[O:3][CX4:4]>>[#6:1][C:2](=O)O.[O:3][CX4:4]",
     "category": "cn_co", "priority": 90, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "开链酸酐醇解/酚解断键 (乙酸酐)", "smarts": "[c:3][O:2][C:1](=O)[CH3]>>[c:3][O:2].CC(=O)OC(C)=O",
     "category": "cn_co", "priority": 95, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 333.15, "has_water": False},
    {"name": "开链酸酐醇解/酚解断键 (通用)", "smarts": "[#6:1][C:2](=O)[O:3][#6:4]>>[#6:1][C:2](=O)OC(=O)[#6:1].[O:3][#6:4]",
     "category": "cn_co", "priority": 82, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 333.15, "has_water": False},
    {"name": "环状酸酐开环醇解断键", "smarts": "O=C(O)[#6:1][#6:2][C:3](=O)[O:4][#6:5]>>O=C1[#6:1][#6:2][C:3](=O)O1.[O:4][#6:5]",
     "category": "cn_co", "priority": 86, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 333.15, "has_water": False},
    {"name": "开链酸酐氨解断键 (乙酰化)", "smarts": "[#7;H1,H0:3][C:1](=O)[CH3]>>[#7:3].CC(=O)OC(C)=O",
     "category": "cn_co", "priority": 96, "extra": [], "cats": [], "temp_k": 313.15, "has_water": False},
    {"name": "酰氯氨解断键", "smarts": "[#6:1][C:2](=O)[#7;H2,H1,H0:3]>>[#6:1][C:2](=O)Cl.[#7:3]",
     "category": "cn_co", "priority": 94, "extra": [], "cats": [], "temp_k": 303.15, "has_water": False},
    {"name": "羧酸+胺 DCC 缩合断键", "smarts": "[#6:1][C:2](=O)[#7;H2,H1,H0:3]>>[#6:1][C:2](=O)O.[#7:3]",
     "category": "cn_co", "priority": 80, "extra": ["C(=NC1CCCCC1)=NC1CCCCC1"], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "Baeyer-Villiger 环酮氧化扩环断键", "smarts": "[C:1](=O)[O][#6;R:2]>>[C:1](=O)[#6;R:2]",
     "category": "ring", "priority": 74, "extra": ["O=C(OO)c1cccc(Cl)c1"], "cats": [], "temp_k": 308.15, "has_water": False},
    {"name": "Baeyer-Villiger 芳酮氧化制酚酯断键", "smarts": "[c:1][O][C:2](=O)[#6:3]>>[c:1][C:2](=O)[#6:3]",
     "category": "fgi", "priority": 64, "extra": ["O=C(OO)c1cccc(Cl)c1"], "cats": [], "temp_k": 308.15, "has_water": False},
    {"name": "羧酸 SOCl2 酰氯化断键", "smarts": "[#6:1][C:2](=O)Cl>>[#6:1][C:2](=O)O",
     "category": "fgi", "priority": 88, "extra": ["O=S(Cl)Cl"], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "羧酸草酰氯酰氯化断键", "smarts": "[#6:1][C:2](=O)Cl>>[#6:1][C:2](=O)O",
     "category": "fgi", "priority": 75, "extra": ["O=C(Cl)C(=O)Cl"], "cats": [], "temp_k": 298.15, "has_water": False},

    # ---------- 2. 格氏 / 有机锂 (严格 2 步无水+水解闭环) ----------
    {"name": "格氏试剂+醛制仲醇 (2步)", "smarts": "[CX4H1:1]([OH1])[#6:2]>>[CX3H1:1]=O.[#6:2][Mg]Br",
     "category": "cc", "priority": 88, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "格氏试剂+醛制仲醇 (交换R, 2步)", "smarts": "[CX4H1:1]([OH1])[#6:2]>>[CX3H1:2]=O.[#6:1][Mg]Br",
     "category": "cc", "priority": 85, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "格氏试剂+酮制叔醇 (2步)", "smarts": "[CX4H0:1]([OH1])([#6:2])([#6:3])>>[#6:2][C:1](=O)[#6:3].",
     "category": "cc", "priority": 86, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False, "skip_compile": True},
    {"name": "格氏试剂+酮制叔醇 (C-R, 2步)", "smarts": "[#6:4][CX4H0:1]([OH1])([#6:2])[#6:3]>>[#6:2][C:1](=O)[#6:3].[#6:4][Mg]Br",
     "category": "cc", "priority": 84, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "格氏试剂+环氧乙烷增二碳制伯醇 (2步)", "smarts": "[#6:1][CX4H2][CX4H2][OH1]>>[#6:1][Mg]Br.C1CO1",
     "category": "cc", "priority": 82, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "格氏试剂+CO2 羧化制羧酸 (2步)", "smarts": "[#6:1][CX3](=O)[OH1]>>[#6:1][Mg]Br",
     "category": "cc", "priority": 80, "extra": ["O=C=O"], "cats": [], "temp_k": 253.15, "has_water": False,
     "two_step": {"s2_extra": ["Cl"], "s2_cats": [], "s2_temp_k": 283.15, "s2_water": True}},
    {"name": "格氏试剂+腈制酮 (2步)", "smarts": "[#6:1][C:2](=O)[#6:3]>>[#6:1][Mg]Br.[#6:3]C#N",
     "category": "cc", "priority": 78, "extra": [], "cats": [], "temp_k": 313.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "芳/烷溴制备格氏试剂", "smarts": "[#6:1][Mg]Br>>[#6:1]Br",
     "category": "fgi", "priority": 90, "extra": ["[Mg]"], "cats": [], "temp_k": 318.15, "has_water": False},
    {"name": "芳/烷氯制备格氏试剂", "smarts": "[#6:1][Mg]Cl>>[#6:1]Cl",
     "category": "fgi", "priority": 76, "extra": ["[Mg]"], "cats": [], "temp_k": 328.15, "has_water": False},
    {"name": "有机硼酸由格氏试剂+B(OMe)3 制备", "smarts": "[c,#6:1]B(O)O>>[#6:1][Mg]Br",
     "category": "fgi", "priority": 85, "extra": ["COB(OC)OC", "O"], "cats": [], "temp_k": 253.15, "has_water": False},
    {"name": "芳/烷锂+醛制仲醇 (2步)", "smarts": "[CX4H1:1]([OH1])[#6:2]>>[CX3H1:1]=O.[Li][#6:2]",
     "category": "cc", "priority": 76, "extra": [], "cats": [], "temp_k": 213.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},

    # ---------- 3. 过渡金属偶联 ----------
    {"name": "Suzuki-Miyaura 联芳偶联 (Ar-Br)", "smarts": "[c:1]-[c:2]>>[c:1]Br.[c:2]B(O)O",
     "category": "cc", "priority": 94, "extra": ["O=C([O-])[O-].[K+].[K+]"], "cats": ["Pd(PPh3)4"], "temp_k": 363.15, "has_water": False},
    {"name": "Suzuki-Miyaura 联芳偶联 (Ar-I)", "smarts": "[c:1]-[c:2]>>[c:1]I.[c:2]B(O)O",
     "category": "cc", "priority": 92, "extra": ["O=C([O-])[O-].[K+].[K+]"], "cats": ["Pd(PPh3)4"], "temp_k": 353.15, "has_water": False},
    {"name": "Heck 芳基烯基化偶联 (Ar-Br)", "smarts": "[c:1]/[CX3:2]=[CX3:3]>>[c:1]Br.[CX3:2]=[CX3:3]",
     "category": "cc", "priority": 86, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 383.15, "has_water": False},
    {"name": "Heck 芳基烯基化偶联 (无立体)", "smarts": "[c:1][CX3:2]=[CX3:3]>>[c:1]Br.[CX3:2]=[CX3:3]",
     "category": "cc", "priority": 84, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 383.15, "has_water": False},
    {"name": "Sonogashira 芳基炔基化偶联 (Ar-Br)", "smarts": "[c:1][CX2:2]#[CX2:3]>>[c:1]Br.[CX2:2]#[CX2:3]",
     "category": "cc", "priority": 88, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 343.15, "has_water": False},
    {"name": "Sonogashira 芳基炔基化偶联 (Ar-I)", "smarts": "[c:1][CX2:2]#[CX2:3]>>[c:1]I.[CX2:2]#[CX2:3]",
     "category": "cc", "priority": 86, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 333.15, "has_water": False},
    {"name": "Kumada 芳基格氏偶联 (Ar-Br)", "smarts": "[c:1]-[c,#6:2]>>[c:1]Br.[#6:2][Mg]Br",
     "category": "cc", "priority": 72, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 333.15, "has_water": False},

    # ---------- 4. 芳环亲电取代 (EAS) ----------
    {"name": "Friedel-Crafts 芳环酰基化 (酰氯/AlCl3)", "smarts": "[c:1][C:2](=O)[#6:3]>>[cH1:1].[#6:3][C:2](=O)Cl",
     "category": "eas", "priority": 90, "extra": [], "cats": ["AlCl3"], "temp_k": 323.15, "has_water": False},
    {"name": "Friedel-Crafts 芳环乙酰化 (乙酸酐/AlCl3)", "smarts": "[c:1]C(=O)C>>[cH1:1].CC(=O)OC(C)=O",
     "category": "eas", "priority": 91, "extra": [], "cats": ["AlCl3"], "temp_k": 318.15, "has_water": False},
    {"name": "Friedel-Crafts 芳环烷基化 (R-Cl/AlCl3)", "smarts": "[c:1][CX4;!$([CH3]O):2]>>[cH1:1].[CX4:2]Cl",
     "category": "eas", "priority": 74, "extra": [], "cats": ["AlCl3"], "temp_k": 323.15, "has_water": False},
    {"name": "Friedel-Crafts 芳环烷基化 (R-Br/AlCl3)", "smarts": "[c:1][CX4;!$([CH3]O):2]>>[cH1:1].[CX4:2]Br",
     "category": "eas", "priority": 72, "extra": [], "cats": ["AlCl3"], "temp_k": 323.15, "has_water": False},
    {"name": "芳环混酸硝化断键", "smarts": "[c:1][N+](=O)[O-]>>[cH1:1]",
     "category": "eas", "priority": 90, "extra": ["O=[N+]([O-])O"], "cats": ["O=S(=O)(O)O"], "temp_k": 328.15, "has_water": False},
    {"name": "芳环催化溴代断键", "smarts": "[c:1]Br>>[cH1:1]",
     "category": "eas", "priority": 88, "extra": ["BrBr"], "cats": ["FeBr3"], "temp_k": 318.15, "has_water": False},
    {"name": "芳环催化氯代断键", "smarts": "[c:1]Cl>>[cH1:1]",
     "category": "eas", "priority": 86, "extra": ["ClCl"], "cats": ["FeCl3"], "temp_k": 318.15, "has_water": False},
    {"name": "芳环浓硫酸磺化断键", "smarts": "[c:1]S(=O)(=O)O>>[cH1:1]",
     "category": "eas", "priority": 84, "extra": ["O=S(=O)(O)O"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "Reimer-Tiemann 酚邻位甲酰化断键", "smarts": "[c:1]([OH1])[c:2]C=O>>[c:1]([OH1])[cH1:2]",
     "category": "eas", "priority": 82, "extra": ["ClC(Cl)Cl", "[Na+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "Kolbe-Schmitt 酚邻位羧化断键", "smarts": "[c:1]([OH1])[c:2]C(=O)O>>[c:1]([OH1])[cH1:2]",
     "category": "eas", "priority": 86, "extra": ["O=C=O", "[Na+].[OH-]"], "cats": [], "temp_k": 413.15, "has_water": False},
    {"name": "Vilsmeier-Haack 富电子芳环甲酰化 (2步)", "smarts": "[c:1][CH1]=O>>[cH1:1]",
     "category": "eas", "priority": 78, "extra": ["CN(C)C=O", "O=P(Cl)(Cl)Cl"], "cats": [], "temp_k": 323.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 313.15, "s2_water": True}},
    {"name": "Gattermann-Koch 芳环甲酰化断键", "smarts": "[c:1][CH1]=O>>[cH1:1]",
     "category": "eas", "priority": 72, "extra": ["[C-]#[O+]"], "cats": ["AlCl3"], "temp_k": 323.15, "has_water": False},

    # ---------- 5. 烯化 / 缩合 / 共轭加成 / 增碳 ----------
    {"name": "Wittig 烯化断键 (端烯/甲基叶立德)", "smarts": "[#6:1][CX3:2]=[CH2]>>[#6:1][C:2]=O.[CH2-][P+](c1ccccc1)(c1ccccc1)c1ccccc1",
     "category": "cc", "priority": 86, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "Wittig 烯化断键 (内烯)", "smarts": "[#6:1][CX3:2]=[CX3:3][#6:4]>>[#6:1][C:2]=O.[#6:4][CH-][P+](c1ccccc1)(c1ccccc1)c1ccccc1",
     "category": "cc", "priority": 82, "extra": [], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "Wittig 季鏻Br盐 n-BuLi 制叶立德", "smarts": "[#6-:1][P+:2](c3ccccc3)(c4ccccc4)c5ccccc5>>([#6:1][P+:2](c3ccccc3)(c4ccccc4)c5ccccc5.[Br-])",
     "category": "fgi", "priority": 85, "extra": ["[Li][CH2]CCC"], "cats": [], "temp_k": 253.15, "has_water": False},
    {"name": "Wittig 季鏻I盐 n-BuLi 制叶立德", "smarts": "[CH2-][P+:2](c3ccccc3)(c4ccccc4)c5ccccc5>>(C[P+:2](c3ccccc3)(c4ccccc4)c5ccccc5.[I-])",
     "category": "fgi", "priority": 90, "extra": ["[Li][CH2]CCC"], "cats": [], "temp_k": 253.15, "has_water": False},
    {"name": "季鏻Br盐由 PPh3 + R-Br 制备", "smarts": "([CX4:1][P+](c2ccccc2)(c3ccccc3)c4ccccc4.[Br-])>>[CX4:1]Br.c1ccc(P(c2ccccc2)c2ccccc2)cc1",
     "category": "cn_co", "priority": 85, "extra": [], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "HWE 烯化断键 (α,β-不饱和乙酯)", "smarts": "[#6:1][CH1]=[CH1]C(=O)OCC>>[#6:1]C=O",
     "category": "cc", "priority": 90, "extra": ["CCOC(=O)CP(=O)(OCC)OCC", "[Na+].[H-]"], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "Knoevenagel 缩合断键 (不饱和酸)", "smarts": "[#6:1][CH1]=[CH1]C(=O)O>>[#6:1]C=O",
     "category": "cc", "priority": 88, "extra": ["O=C(O)CC(=O)O"], "cats": ["C1CCNC1"], "temp_k": 363.15, "has_water": False},
    {"name": "Knoevenagel 缩合断键 (丙二酸二乙酯)", "smarts": "[#6:1][CH1]=C(C(=O)OCC)C(=O)OCC>>[#6:1]C=O",
     "category": "cc", "priority": 88, "extra": ["CCOC(=O)CC(=O)OCC"], "cats": ["C1CCNC1"], "temp_k": 353.15, "has_water": False},
    {"name": "Claisen-Schmidt 交叉羟醛缩合断键", "smarts": "[c:1][CH1]=[CH1][C:2](=O)[#6:3]>>[c:1]C=O.[CH3][C:2](=O)[#6:3]",
     "category": "cc", "priority": 86, "extra": [], "cats": ["[Na+].[OH-]"], "temp_k": 323.15, "has_water": False},
    {"name": "aza-Michael 1,4-共轭加成断键", "smarts": "[#7:1][CH2][CH2][C:2](=O)[#6,#8:3]>>[#7:1].[CH2]=[CH1][C:2](=O)[#6,#8:3]",
     "category": "cn_co", "priority": 76, "extra": [], "cats": [], "temp_k": 313.15, "has_water": False},
    {"name": "aza-Michael 丙烯腈加成断键", "smarts": "[#7:1][CH2][CH2]C#N>>[#7:1].C=CC#N",
     "category": "cn_co", "priority": 78, "extra": [], "cats": [], "temp_k": 313.15, "has_water": False},
    {"name": "Kolbe 氰化增碳断键 (R-Br)", "smarts": "[CX4:1]C#N>>[CX4:1]Br",
     "category": "cc", "priority": 84, "extra": ["[C-]#N.[Na+]"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "Kolbe 氰化增碳断键 (R-Cl)", "smarts": "[CX4:1]C#N>>[CX4:1]Cl",
     "category": "cc", "priority": 78, "extra": ["[C-]#N.[Na+]"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "氰醇亲核加成断键", "smarts": "[CX4:1]([OH1])C#N>>[CX3:1]=O",
     "category": "cc", "priority": 78, "extra": ["[C-]#N.[Na+]", "Cl"], "cats": [], "temp_k": 298.15, "has_water": False},

    # ---------- 6. 周环 / 卡宾 ----------
    {"name": "Diels-Alder [4+2] 环加成逆拆", "smarts": "[#6;R:1]1[#6;R:2]=[#6;R:3][#6;R:4][#6;R:5][#6;R:6]1>>[#6:1]=[#6:2]-[#6:3]=[#6:4].[#6:5]=[#6:6]",
     "category": "ring", "priority": 86, "extra": [], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "Simmons-Smith 环丙烷化逆拆", "smarts": "[#6;R:1]1[#6;R:2][CH2;R]1>>[#6:1]=[#6:2]",
     "category": "ring", "priority": 84, "extra": ["ICI", "[Zn]"], "cats": [], "temp_k": 303.15, "has_water": False},
    {"name": "二氯卡宾环丙烷化逆拆 (CHCl3/NaOH)", "smarts": "[#6;R:1]1[#6;R:2][C;R](Cl)(Cl)1>>[#6:1]=[#6:2]",
     "category": "ring", "priority": 84, "extra": ["ClC(Cl)Cl", "[Na+].[OH-]"], "cats": [], "temp_k": 273.15, "has_water": False},
    {"name": "二溴卡宾环丙烷化逆拆 (CHBr3/NaOH)", "smarts": "[#6;R:1]1[#6;R:2][C;R](Br)(Br)1>>[#6:1]=[#6:2]",
     "category": "ring", "priority": 82, "extra": ["BrC(Br)Br", "[Na+].[OH-]"], "cats": [], "temp_k": 273.15, "has_water": False},
    {"name": "Doering-Moore-Skattebøl 丙二烯逆拆 (t-BuLi)", "smarts": "[#6:1]=[CX2:2]=[#6:3]>>[#6:1]1[#6:3][C:2](Cl)(Cl)1",
     "category": "ring", "priority": 88, "extra": ["[Li][C](C)(C)C"], "cats": [], "temp_k": 223.15, "has_water": False},
    {"name": "Doering-Moore-Skattebøl 丙二烯逆拆 (MeLi)", "smarts": "[#6:1]=[CX2:2]=[#6:3]>>[#6:1]1[#6:3][C:2](Cl)(Cl)1",
     "category": "ring", "priority": 84, "extra": ["[Li][CH3]"], "cats": [], "temp_k": 223.15, "has_water": False},

    # ---------- 7. 还原 FGI ----------
    {"name": "醛 NaBH4 还原制伯醇", "smarts": "[#6:1][CH2][OH1]>>[#6:1]C=O",
     "category": "fgi", "priority": 84, "extra": ["[BH4-].[Na+]", "O"], "cats": [], "temp_k": 298.15, "has_water": True},
    {"name": "酮 NaBH4 还原制仲醇", "smarts": "[#6:1][CH1]([OH1])[#6:2]>>[#6:1]C(=O)[#6:2]",
     "category": "fgi", "priority": 84, "extra": ["[BH4-].[Na+]", "O"], "cats": [], "temp_k": 298.15, "has_water": True},
    {"name": "羧酸 LiAlH4 还原制伯醇 (2步)", "smarts": "[#6:1][CH2][OH1]>>[#6:1]C(=O)O",
     "category": "fgi", "priority": 76, "extra": ["[AlH4-].[Li+]"], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "羧酸 BH3·THF 还原制伯醇 (2步)", "smarts": "[#6:1][CH2][OH1]>>[#6:1]C(=O)O",
     "category": "fgi", "priority": 74, "extra": ["[BH3-][O+]1CCCC1"], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "酯 LiAlH4 还原制伯醇 (2步)", "smarts": "[#6:1][CH2][OH1]>>[#6:1]C(=O)OCC",
     "category": "fgi", "priority": 64, "extra": ["[AlH4-].[Li+]"], "cats": [], "temp_k": 298.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "有机腈 LiAlH4 还原制伯胺 (2步)", "smarts": "[#6:1][CH2][NH2]>>[#6:1]C#N",
     "category": "fgi", "priority": 82, "extra": ["[AlH4-].[Li+]"], "cats": [], "temp_k": 313.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "有机腈 BH3·THF 还原制伯胺", "smarts": "[#6:1][CH2][NH2]>>[#6:1]C#N",
     "category": "fgi", "priority": 78, "extra": ["[BH3-][O+]1CCCC1", "O"], "cats": [], "temp_k": 313.15, "has_water": False},
    {"name": "酰胺 BH3·THF 还原制胺", "smarts": "[#6:1][CH2][#7;H2,H1,H0:2]>>[#6:1]C(=O)[#7:2]",
     "category": "fgi", "priority": 76, "extra": ["[BH3-][O+]1CCCC1", "O"], "cats": [], "temp_k": 323.15, "has_water": False},
    {"name": "芳基硝基催化加氢制芳胺", "smarts": "[c:1][NH2]>>[c:1][N+](=O)[O-]",
     "category": "fgi", "priority": 88, "extra": ["[H][H]"], "cats": ["Pd/C"], "temp_k": 313.15, "has_water": False},
    {"name": "芳基硝基铁粉/盐酸还原制芳胺", "smarts": "[c:1][NH2]>>[c:1][N+](=O)[O-]",
     "category": "fgi", "priority": 86, "extra": ["[Fe]", "Cl"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "芳酮 Clemmensen 脱氧还原成芳烷", "smarts": "[c:1][CH2][#6:2]>>[c:1]C(=O)[#6:2]",
     "category": "fgi", "priority": 84, "extra": ["[Zn]", "Cl"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "芳酮 Clemmensen 脱氧还原 (甲基)", "smarts": "[c:1][CH3]>>[c:1]C=O",
     "category": "fgi", "priority": 70, "extra": ["[Zn]", "Cl"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "烯烃 Pd/C 催化加氢成烷烃", "smarts": "[CX4:1][CX4:2]>>[CX3:1]=[CX3:2]",
     "category": "fgi", "priority": 52, "extra": ["[H][H]"], "cats": ["Pd/C"], "temp_k": 308.15, "has_water": False},
    {"name": "炔烃 Lindlar 半氢化制顺烯烃", "smarts": "[#6:1]/[CH1:2]=[CH1:3]\\[#6:4]>>[#6:1][C:2]#[C:3][#6:4]",
     "category": "fgi", "priority": 80, "extra": ["[H][H]"], "cats": ["Lindlar"], "temp_k": 298.15, "has_water": False},
    {"name": "内炔 Na/NH3 反式半还原制反烯烃", "smarts": "[#6:1]/[CH1:2]=[CH1:3]/[#6:4]>>[#6:1][C:2]#[C:3][#6:4]",
     "category": "fgi", "priority": 80, "extra": ["[Na]", "N"], "cats": [], "temp_k": 233.15, "has_water": False},
    {"name": "环氧化物 LiAlH4 还原开环制醇 (2步)", "smarts": "[#6:1][CH1]([OH1])[CH3]>>[#6:1]C1CO1",
     "category": "fgi", "priority": 70, "extra": ["[AlH4-].[Li+]"], "cats": [], "temp_k": 308.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "酯 DIBAL-H 低温还原制醛 (2步)", "smarts": "[#6:1][CH1]=O>>[#6:1]C(=O)OCC",
     "category": "fgi", "priority": 68, "extra": ["CC(C)[CH2][AlH][CH2]C(C)C"], "cats": [], "temp_k": 203.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "腈 DIBAL-H 低温还原制醛 (2步)", "smarts": "[#6:1][CH1]=O>>[#6:1]C#N",
     "category": "fgi", "priority": 68, "extra": ["CC(C)[CH2][AlH][CH2]C(C)C"], "cats": [], "temp_k": 203.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},

    # ---------- 8. 氧化 FGI ----------
    {"name": "伯醇 PCC 温和氧化制醛", "smarts": "[#6:1][CH1]=O>>[#6:1]CO",
     "category": "fgi", "priority": 82, "extra": ["O=[Cr](=O)([O-])Cl.[nH+]1ccccc1"], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "仲醇 PCC 温和氧化制酮", "smarts": "[#6:1][C](=O)[#6:2]>>[#6:1]C(O)[#6:2]",
     "category": "fgi", "priority": 82, "extra": ["O=[Cr](=O)([O-])Cl.[nH+]1ccccc1"], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "醛 KMnO4 氧化制羧酸", "smarts": "[#6:1]C(=O)O>>[#6:1]C=O",
     "category": "fgi", "priority": 76, "extra": ["[K+].[O]=[Mn](=[O])(=[O])[O-]", "O=S(=O)(O)O"], "cats": [], "temp_k": 323.15, "has_water": True},
    {"name": "伯醇 KMnO4 氧化制羧酸", "smarts": "[#6:1]C(=O)O>>[#6:1]CO",
     "category": "fgi", "priority": 78, "extra": ["[K+].[O]=[Mn](=[O])(=[O])[O-]", "O=S(=O)(O)O"], "cats": [], "temp_k": 333.15, "has_water": True},
    {"name": "甲苯侧链 KMnO4 氧化制芳甲酸", "smarts": "[c:1]C(=O)O>>[c:1]C",
     "category": "fgi", "priority": 82, "extra": ["[K+].[O]=[Mn](=[O])(=[O])[O-]", "O=S(=O)(O)O"], "cats": [], "temp_k": 373.15, "has_water": True},
    {"name": "有机腈酸催化水解制羧酸", "smarts": "[#6:1]C(=O)O>>[#6:1]C#N",
     "category": "fgi", "priority": 82, "extra": ["O"], "cats": ["O=S(=O)(O)O"], "temp_k": 373.15, "has_water": True},
    {"name": "烯烃 mCPBA 环氧化", "smarts": "[#6:1]1[#6:2]O1>>[#6:1]=[#6:2]",
     "category": "fgi", "priority": 86, "extra": ["O=C(OO)c1cccc(Cl)c1"], "cats": [], "temp_k": 298.15, "has_water": False},
    {"name": "烯烃冷稀 KMnO4 顺式双羟化制邻二醇", "smarts": "[#6:1]([OH1])[#6:2]([OH1])>>[#6:1]=[#6:2]",
     "category": "fgi", "priority": 82, "extra": ["[K+].[O]=[Mn](=[O])(=[O])[O-]", "O"], "cats": [], "temp_k": 283.15, "has_water": True},

    # ---------- 9. 卤代 / 醚 / 脱保护 / 烯烃 / 胺 / 杂原子 ----------
    {"name": "醇 PBr3 亲核溴代", "smarts": "[CX4:1]Br>>[CX4:1]O",
     "category": "fgi", "priority": 80, "extra": ["BrP(Br)Br"], "cats": [], "temp_k": 303.15, "has_water": False},
    {"name": "醇 SOCl2 亲核氯代", "smarts": "[CX4:1]Cl>>[CX4:1]O",
     "category": "fgi", "priority": 80, "extra": ["O=S(Cl)Cl"], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "醇 HBr 亲核溴代", "smarts": "[CX4:1]Br>>[CX4:1]O",
     "category": "fgi", "priority": 74, "extra": ["Br"], "cats": [], "temp_k": 353.15, "has_water": True},
    {"name": "苄位 NBS 自由基溴代", "smarts": "[c:1][CX4:2]Br>>[c:1][CX4:2]",
     "category": "fgi", "priority": 86, "extra": ["O=C1CCC(=O)N1Br"], "cats": ["AIBN"], "temp_k": 343.15, "has_water": False},
    {"name": "端烯 BH3·THF 硼氢化-氧化反马氏制伯醇", "smarts": "[#6:1][CH1][CH2][OH1]>>[#6:1][CH1]=[CH2]",
     "category": "fgi", "priority": 78, "extra": ["[BH3-][O+]1CCCC1", "OO"], "cats": ["[Na+].[OH-]"], "temp_k": 298.15, "has_water": False},
    {"name": "烯烃酸催化马氏水合成醇", "smarts": "[CX4:1]([OH1])[CX4:2]>>[CX3:1]=[CX3:2]",
     "category": "fgi", "priority": 72, "extra": ["O"], "cats": ["O=S(=O)(O)O"], "temp_k": 353.15, "has_water": True},
    {"name": "酚+R-Br 碳酸钾一锅 Williamson 醚化", "smarts": "[c:1][O][CX4;H1,H2,H3:2]>>[c:1]O.[CX4:2]Br",
     "category": "cn_co", "priority": 90, "extra": ["O=C([O-])[O-].[K+].[K+]"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "酚+R-I 碳酸钾一锅 Williamson 醚化", "smarts": "[c:1][O][CX4;H1,H2,H3:2]>>[c:1]O.[CX4:2]I",
     "category": "cn_co", "priority": 88, "extra": ["O=C([O-])[O-].[K+].[K+]"], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "酚+R-Cl 碳酸钾一锅 Williamson 醚化", "smarts": "[c:1][O][CX4;H1,H2,H3:2]>>[c:1]O.[CX4:2]Cl",
     "category": "cn_co", "priority": 84, "extra": ["O=C([O-])[O-].[K+].[K+]"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "醇+R-Br LiOH 一锅 Williamson 醚化", "smarts": "[CX4:1][O][CX4;H1,H2,H3:2]>>[CX4:1]O.[CX4:2]Br",
     "category": "cn_co", "priority": 80, "extra": ["[Li+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "醇+R-Br LiOH 一锅 Williamson 醚化 (交换)", "smarts": "[CX4;H1,H2,H3:1][O][CX4:2]>>[CX4:2]O.[CX4:1]Br",
     "category": "cn_co", "priority": 78, "extra": ["[Li+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "芳基甲醚 BBr3 脱甲基制酚", "smarts": "[c:1][OH1]>>[c:1]OC",
     "category": "fgi", "priority": 66, "extra": ["BrB(Br)Br", "O"], "cats": [], "temp_k": 298.15, "has_water": True},
    {"name": "醇酸催化脱水成烯", "smarts": "[CX3:1]=[CX3:2]>>[CX4:1][CX4:2]O",
     "category": "fgi", "priority": 68, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 413.15, "has_water": False},
    {"name": "卤代烷 KOtBu E2 消除成烯", "smarts": "[CX3:1]=[CX3:2]>>[CX4:1][CX4:2]Br",
     "category": "fgi", "priority": 66, "extra": ["CC(C)(C)[O-].[K+]"], "cats": [], "temp_k": 323.15, "has_water": False},
    {"name": "芳胺低温重氮化制重氮盐", "smarts": "([c:1][N+]#N.[Cl-])>>[c:1]N",
     "category": "fgi", "priority": 86, "extra": ["O=N[O-].[Na+]", "Cl"], "cats": [], "temp_k": 275.15, "has_water": True},
    {"name": "重氮盐 Sandmeyer 氯代", "smarts": "[c:1]Cl>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 74, "extra": [], "cats": ["CuCl"], "temp_k": 323.15, "has_water": True},
    {"name": "重氮盐 Sandmeyer 溴代", "smarts": "[c:1]Br>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 74, "extra": ["[Br-].[Na+]"], "cats": ["CuBr"], "temp_k": 323.15, "has_water": True},
    {"name": "重氮盐 Sandmeyer 氰化", "smarts": "[c:1]C#N>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 80, "extra": ["[C-]#N.[Na+]"], "cats": ["CuCN"], "temp_k": 323.15, "has_water": True},
    {"name": "重氮盐 Balz-Schiemann 氟化", "smarts": "[c:1]F>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 82, "extra": ["F[B-](F)(F)F.[H+]"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "伯/仲胺+R-Br SN2 烷基化制胺", "smarts": "[#7;H1,H0;!$(NC=O):1][CX4;H1,H2,H3:2]>>[#7:1].[CX4:2]Br",
     "category": "cn_co", "priority": 78, "extra": [], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "伯/仲胺+R-Cl SN2 烷基化制胺", "smarts": "[#7;H1,H0;!$(NC=O):1][CX4;H1,H2,H3:2]>>[#7:1].[CX4:2]Cl",
     "category": "cn_co", "priority": 74, "extra": [], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "醛酮+伯胺缩合制亚胺 (Schiff 碱)", "smarts": "[#6:1]=[#7:2][#6:3]>>[#6:1]=O.[NH2][#6:3]",
     "category": "cn_co", "priority": 86, "extra": [], "cats": [], "temp_k": 348.15, "has_water": False},
    {"name": "醛酮+羟胺缩合制肟", "smarts": "[#6:1]=[#7][OH1]>>[#6:1]=O",
     "category": "cn_co", "priority": 84, "extra": ["NO"], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "乙二醇缩醛/缩酮保护断键", "smarts": "[CX4:1]1OCCO1>>[CX3:1]=O",
     "category": "cn_co", "priority": 80, "extra": ["OCCO"], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "伯胺 Boc 保护断键", "smarts": "[#7:1]C(=O)OC(C)(C)C>>[#7:1]",
     "category": "cn_co", "priority": 86, "extra": ["CC(C)(C)OC(=O)OC(=O)OC(C)(C)C"], "cats": [], "temp_k": 313.15, "has_water": False},
    {"name": "芳胺+醛酮缩合还原制仲胺 (2步)", "smarts": "[#6:1][CH2][NH1][c:2]>>[#6:1]C=O.[c:2]N",
     "category": "cn_co", "priority": 80, "extra": [], "cats": [], "temp_k": 348.15, "has_water": False,
     "two_step": {"s2_extra": ["[BH4-].[Na+]", "O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "伯/仲胺+环氧化物开环制 β-氨基醇", "smarts": "[#7:1][CH2][CH1]([OH1])[#6:2]>>[#7:1].[#6:2]C1CO1",
     "category": "cn_co", "priority": 80, "extra": [], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "醇 TBS 硅醚保护断键", "smarts": "[#6:1][O][Si](C)(C)C(C)(C)C>>[#6:1]O",
     "category": "cn_co", "priority": 78, "extra": ["CC(C)(C)[Si](C)(C)Cl"], "cats": ["CCN(CC)CC"], "temp_k": 298.15, "has_water": False},

    # ---------- 10. 经典杂环、多环芳烃与笼状骨架 ----------
    {"name": "Demko-Sharpless 四唑 [3+2] 逆拆", "smarts": "[#6:1][c:2]1nn[nH]n1>>[#6:1][C:2]#N",
     "category": "ring", "priority": 94, "extra": ["[N-]=[N+]=[N-].[Na+]", "[Cl-].[NH4+]"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "HCN 四唑 [3+2] 逆拆", "smarts": "[cH1:1]1nn[nH]n1>>[CH1:1]#N",
     "category": "ring", "priority": 94, "extra": ["[N-]=[N+]=[N-].[Na+]", "[Cl-].[NH4+]"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "Huisgen 1H-1,2,3-三唑逆拆", "smarts": "[#6:1][c:2]1[cH1:3]n[nH]n1>>[#6:1][C:2]#[CH1:3]",
     "category": "ring", "priority": 92, "extra": ["[N-]=[N+]=[N-].[Na+]", "[Cl-].[NH4+]"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "乙炔 1H-1,2,3-三唑逆拆", "smarts": "[cH1:1]1[cH1:2]n[nH]n1>>[CH1:1]#[CH1:2]",
     "category": "ring", "priority": 92, "extra": ["[N-]=[N+]=[N-].[Na+]", "[Cl-].[NH4+]"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "CuAAC 点击化学 1,4-二取代三唑逆拆", "smarts": "[#6:1]n1cc([#6:2])nn1>>[#6:1]N=[N+]=[N-].[#6:2]C#C",
     "category": "ring", "priority": 92, "extra": [], "cats": ["CuSO4"], "temp_k": 303.15, "has_water": False},
    {"name": "Debus-Radziszewski 咪唑逆拆", "smarts": "[cH1:1]1[cH1:2][nH][cH1:3]n1>>[CH1:1](=O)[CH1:2]=O.[CH2:3]=O",
     "category": "ring", "priority": 90, "extra": ["N"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "Debus-Radziszewski 2-取代咪唑逆拆", "smarts": "[cH1:1]1[cH1:2][nH][c:3]([#6:4])n1>>[CH1:1](=O)[CH1:2]=O.[#6:4][CH1:3]=O",
     "category": "ring", "priority": 88, "extra": ["N"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "Knorr 1,3-二酮+肼吡唑逆拆", "smarts": "[#6:1][c:2]1[cH1:3][c:4]([#6:5])[nH]n1>>[#6:1][C:2](=O)[CH2:3][C:4](=O)[#6:5]",
     "category": "ring", "priority": 88, "extra": ["NN"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "邻苯二胺+羧酸苯并咪唑逆拆", "smarts": "[c:1]12[c:2][c:3][c:4][c:5][c:6]1[nH][c:7]([#6,#1:8])[n]2>>[c:1]1([NH2])[c:2][c:3][c:4][c:5][c:6]1[NH2].[#6,#1:8][C:7](=O)O",
     "category": "ring", "priority": 88, "extra": [], "cats": ["Cl"], "temp_k": 373.15, "has_water": False},
    {"name": "巴比妥酸/苯巴比妥逆拆", "smarts": "O=C1[C:1]C(=O)NC(=O)N1>>CCOC(=O)[C:1]C(=O)OCC.NC(N)=O",
     "category": "ring", "priority": 94, "extra": [], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "9,10-蒽醌 Zn/HCl 脱氧制蒽逆拆", "smarts": "[cH1]1[c:1]2[c:2][c:3][c:4][c:5][c:6]2[cH1][c:7]2[c:8][c:9][c:10][c:11][c:12]21>>O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2C(=O)[c:7]2[c:8][c:9][c:10][c:11][c:12]21",
     "category": "fgi", "priority": 96, "extra": ["[Zn]", "Cl"], "cats": [], "temp_k": 373.15, "has_water": False},
    {"name": "9,10-二氢蒽脱氢芳构化制蒽逆拆", "smarts": "[c:1]12[cH1][c:3]3[c:4][c:5][c:6][c:7][c:8]3[cH1][c:2]1[c:9][c:10][c:11][c:12]2>>[c:1]12[CH2][c:3]3[c:4][c:5][c:6][c:7][c:8]3[CH2][c:2]1[c:9][c:10][c:11][c:12]2",
     "category": "fgi", "priority": 84, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "Mallory 光化学氧化关环制菲逆拆", "smarts": "[cH1:1]1[cH1:8][c:9]2[c:10][c:11][c:12][c:13][c:14]2[c:3]2[c:2]1[c:7][c:6][c:5][c:4]2>>[CH1:1]([c:2]1[cH1:3][c:4][c:5][c:6][c:7]1)=[CH1:8][c:9]1[cH1:10][c:11][c:12][c:13][c:14]1",
     "category": "ring", "priority": 94, "extra": ["II"], "cats": ["hv"], "temp_k": 303.15, "has_water": False},
    {"name": "9,10-二氢菲脱氢芳构化制菲逆拆", "smarts": "[c:1]12[cH1][cH1][c:8]3[c:9][c:10][c:11][c:12][c:13]3[c:2]1[c:3][c:4][c:5][c:6]2>>[c:1]12[CH2][CH2][c:8]3[c:9][c:10][c:11][c:12][c:13]3[c:2]1[c:3][c:4][c:5][c:6]2",
     "category": "fgi", "priority": 84, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "四氢咔唑脱氢芳构化制咔唑逆拆", "smarts": "[c:1]12[c:2][c:3][c:4][c:5][c:6]1[nH:7][c:8]1[c:9]2[cH1][cH1][cH1][cH1]1>>[c:1]12[c:2][c:3][c:4][c:5][c:6]1[nH:7][c:8]1[c:9]2[CH2][CH2][CH2][CH2]1",
     "category": "fgi", "priority": 94, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "四氢萘脱氢芳构化制萘逆拆", "smarts": "[c:1]12[c:2][c:3][c:4][c:5][c:6]1[cH1][cH1][cH1][cH1]2>>[c:1]12[c:2][c:3][c:4][c:5][c:6]1[CH2][CH2][CH2][CH2]2",
     "category": "fgi", "priority": 82, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "1,4-二氢吡啶脱氢芳构化制吡啶逆拆", "smarts": "[c:1]1[c:2][n:3][c:4][c:5][cH1:6]1>>[#6:1]1=[#6:2][NH1:3][#6:4]=[#6:5][CH2:6]1",
     "category": "fgi", "priority": 82, "extra": [], "cats": ["Pd/C"], "temp_k": 423.15, "has_water": False},
    {"name": "9-芴酮 Wolff-Kishner 脱氧制芴逆拆", "smarts": "[CH2]1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2>>O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2",
     "category": "fgi", "priority": 94, "extra": ["NN"], "cats": ["[K+].[OH-]"], "temp_k": 443.15, "has_water": False},
    {"name": "邻苯基苯甲酰氯闭环制 9-芴酮逆拆", "smarts": "O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2>>O=C(Cl)[c:1]1[c:2][c:3][c:4][c:5][c:6]1-[c:7]1[cH1:8][c:9][c:10][c:11][c:12]1",
     "category": "ring", "priority": 92, "extra": [], "cats": ["AlCl3"], "temp_k": 343.15, "has_water": False},
    {"name": "邻苯基苯甲酸酸催化闭环制 9-芴酮逆拆", "smarts": "O=C1[c:1]2[c:2][c:3][c:4][c:5][c:6]2-[c:7]2[c:8]1[c:9][c:10][c:11][c:12]2>>O=C(O)[c:1]1[c:2][c:3][c:4][c:5][c:6]1-[c:7]1[cH1:8][c:9][c:10][c:11][c:12]1",
     "category": "ring", "priority": 90, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 393.15, "has_water": False},
    {"name": "2'-羟基查尔酮 I2 氧化关环制黄酮逆拆", "smarts": "[c:1]1[c:2][c:3][c:4][c:5]2[o:7][c:10]([#6:11])=[cH1:9][c:8](=O)[c:6]21>>[c:1]1[c:2][c:3][c:4][c:5]([OH1:7])[c:6]1[C:8](=O)[CH1:9]=[CH1:10][#6:11]",
     "category": "ring", "priority": 94, "extra": ["II"], "cats": [], "temp_k": 403.15, "has_water": False},
    {"name": "Perkin 水杨醛+乙酸酐制香豆素逆拆", "smarts": "O=c1ccc2ccccc2o1>>O=Cc1ccccc1O",
     "category": "ring", "priority": 92, "extra": ["CC(=O)OC(C)=O"], "cats": [], "temp_k": 433.15, "has_water": False},
    {"name": "Knoevenagel 水杨醛+丙二酸二乙酯制香豆素-3-甲酸乙酯逆拆", "smarts": "CCOC(=O)c1cc2ccccc2oc1=O>>O=Cc1ccccc1O",
     "category": "ring", "priority": 92, "extra": ["CCOC(=O)CC(=O)OCC"], "cats": ["C1CCNC1"], "temp_k": 353.15, "has_water": False},
    {"name": "邻氨基苯甲醛+酮 Friedlander 喹啉逆拆", "smarts": "[c:1]12[c:2][c:3][c:4][c:5][c:6]1[n:7][c:8]([#6,#1:9])[c:10][cH1:11]2>>[c:1]1([CH1:11]=O)[c:2][c:3][c:4][c:5][c:6]1[NH2:7].[#6,#1:9][C:8](=O)[CH2:10]",
     "category": "ring", "priority": 88, "extra": [], "cats": ["[Na+].[OH-]"], "temp_k": 353.15, "has_water": False},
    {"name": "糖精氧化关环逆拆", "smarts": "O=C1[NH1:3]S(=O)(=O)[c:2]2[c:4][c:5][c:6][c:7][c:1]12>>[c:1]1([CH3])[c:2](S(=O)(=O)[NH2:3])[c:4][c:5][c:6][c:7]1",
     "category": "ring", "priority": 94, "extra": ["[K+].[O]=[Mn](=[O])(=[O])[O-]"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "芳磺酰氯氨解制磺酰胺逆拆", "smarts": "[c:1]S(=O)(=O)[#7;H2,H1,H0:2]>>[c:1]S(=O)(=O)Cl.[#7:2]",
     "category": "cn_co", "priority": 90, "extra": [], "cats": [], "temp_k": 303.15, "has_water": False},
    {"name": "芳环 H2SO4/SOCl2 氯磺化逆拆", "smarts": "[c:1]S(=O)(=O)Cl>>[cH1:1]",
     "category": "eas", "priority": 88, "extra": ["O=S(=O)(O)O", "O=S(Cl)Cl"], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "Ullmann 二芳醚偶联逆拆 (NaOH)", "smarts": "[c:1]O[c:2]>>[c:1]Br.[c:2][OH1]",
     "category": "cn_co", "priority": 88, "extra": ["[Na+].[OH-]"], "cats": [], "temp_k": 423.15, "has_water": False},
    {"name": "Fries 酚酯重排制邻羟基芳酮逆拆", "smarts": "[c:1]([OH1:2])[c:5][C:3](=O)[#6:4]>>[c:1]([O:2][C:3](=O)[#6:4])[cH1:5]",
     "category": "fgi", "priority": 84, "extra": [], "cats": ["AlCl3"], "temp_k": 393.15, "has_water": False},
    {"name": "Buchwald-Hartwig C-N 偶联逆拆 (Ar-Br)", "smarts": "[c:1][#7;H1,H0;!$(NC=O):2]>>[c:1]Br.[#7:2]",
     "category": "cn_co", "priority": 84, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 373.15, "has_water": False},
    {"name": "Buchwald-Hartwig C-N 偶联逆拆 (Ar-I)", "smarts": "[c:1][#7;H1,H0;!$(NC=O):2]>>[c:1]I.[#7:2]",
     "category": "cn_co", "priority": 82, "extra": [], "cats": ["Pd(PPh3)4"], "temp_k": 363.15, "has_water": False},
    {"name": "HVZ 羧酸 α-氯代逆拆 (乙酸)", "smarts": "Cl[CH2:1][C:2](=O)[OH1:3]>>[CH3:1][C:2](=O)[OH1:3]",
     "category": "fgi", "priority": 88, "extra": ["ClCl"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "HVZ 羧酸 α-氯代逆拆 (CH2)", "smarts": "[#6:1][CH1:2](Cl)[C:3](=O)[OH1:4]>>[#6:1][CH2:2][C:3](=O)[OH1:4]",
     "category": "fgi", "priority": 86, "extra": ["ClCl"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "HVZ 羧酸 α-溴代逆拆", "smarts": "[#6:1][CH1:2](Br)[C:3](=O)[OH1:4]>>[#6:1][CH2:2][C:3](=O)[OH1:4]",
     "category": "fgi", "priority": 86, "extra": ["BrBr"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "Wolff-Kishner 芳烷脱氧逆拆", "smarts": "[c:1][CH2][#6:2]>>[c:1]C(=O)[#6:2]",
     "category": "fgi", "priority": 80, "extra": ["NN"], "cats": ["[K+].[OH-]"], "temp_k": 443.15, "has_water": False},
    {"name": "二芳酮 Clemmensen 脱氧逆拆", "smarts": "[c:1][CH2][c:2]>>[c:1]C(=O)[c:2]",
     "category": "fgi", "priority": 86, "extra": ["[Zn]", "Cl"], "cats": [], "temp_k": 373.15, "has_water": False},
    {"name": "Ruzicka 己二酸脱羧关环制环戊酮逆拆", "smarts": "O=C1[CH2:1][CH2:2][CH2:3][CH2:4]1>>O=C(O)[CH2:1][CH2:2][CH2:3][CH2:4]C(=O)O",
     "category": "ring", "priority": 92, "extra": [], "cats": [], "temp_k": 573.15, "has_water": False},
    {"name": "Freund 1,4-二溴丁烷 Zn 关环制环丁烷逆拆", "smarts": "[CH2:1]1[CH2:2][CH2:3][CH2:4]1>>Br[CH2:1][CH2:2][CH2:3][CH2:4]Br",
     "category": "ring", "priority": 92, "extra": ["[Zn]"], "cats": [], "temp_k": 393.15, "has_water": False},
    {"name": "Reppe 乙炔四聚制环辛四烯逆拆", "smarts": "C1=CC=CC=CC=C1>>C#C",
     "category": "ring", "priority": 94, "extra": ["C#C"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "Schleyer 四氢双环戊二烯重排制金刚烷逆拆", "smarts": "C1C2CC3CC1CC(C2)C3>>C1CC2C3CCC(C3)C2C1",
     "category": "ring", "priority": 96, "extra": [], "cats": ["AlCl3"], "temp_k": 453.15, "has_water": False},
    {"name": "双环戊二烯加氢制四氢双环戊二烯逆拆", "smarts": "C1CC2C3CCC(C3)C2C1>>C1=CC2C3C=CC(C3)C2C1",
     "category": "fgi", "priority": 92, "extra": ["[H][H]"], "cats": ["Pd/C"], "temp_k": 333.15, "has_water": False},
    {"name": "1,4-立方烷二甲酸脱羧制立方烷逆拆", "smarts": "C12C3C4C1C5C2C3C45>>O=C(O)C12C3C4C5C3C1C5(C(=O)O)C42",
     "category": "fgi", "priority": 96, "extra": [], "cats": [], "temp_k": 443.15, "has_water": False},
    {"name": "羧酸酯酸水解制羧酸逆拆", "smarts": "[#6:1][C:2](=O)[OH1]>>[#6:1][C:2](=O)OCC",
     "category": "fgi", "priority": 72, "extra": ["O"], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": True},
    {"name": "羧酸甲酯酸水解制羧酸逆拆", "smarts": "[#6:1][C:2](=O)[OH1]>>[#6:1][C:2](=O)OC",
     "category": "fgi", "priority": 72, "extra": ["O"], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": True},
    {"name": "丙二酸热脱羧制一元酸逆拆", "smarts": "[#6:1][CH2:2][C:3](=O)O>>[#6:1][CH1:2](C(=O)O)[C:3](=O)O",
     "category": "fgi", "priority": 76, "extra": [], "cats": [], "temp_k": 433.15, "has_water": False},
    {"name": "β-酮酸热脱羧制酮逆拆", "smarts": "[#6:1][C:2](=O)[CH2:3][#6:4]>>[#6:1][C:2](=O)[CH1:3](C(=O)O)[#6:4]",
     "category": "fgi", "priority": 74, "extra": [], "cats": [], "temp_k": 393.15, "has_water": False},
    {"name": "环烯臭氧化氧化断裂制二元酸逆拆", "smarts": "O=C(O)[CH2:1][CH2:2][CH2:3][CH2:4]C(=O)O>>[CH1:1]1=[CH1:4][CH2:3][CH2:2]1",
     "category": "fgi", "priority": 72, "extra": ["O=[O+][O-]", "OO"], "cats": [], "temp_k": 253.15, "has_water": False},
    {"name": "环烯(C6)臭氧化断裂制己二酸逆拆", "smarts": "O=C(O)CCCCC(=O)O>>C1=CCCCC1",
     "category": "fgi", "priority": 84, "extra": ["O=[O+][O-]", "OO"], "cats": [], "temp_k": 253.15, "has_water": False},
    {"name": "重氮盐水解制酚逆拆", "smarts": "[c:1][OH1]>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 72, "extra": ["O"], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": True},
    {"name": "重氮盐 KI 碘代逆拆", "smarts": "[c:1]I>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 80, "extra": ["[I-].[K+]"], "cats": [], "temp_k": 323.15, "has_water": True},
    {"name": "SNAr 缺电子芳卤羟基化逆拆", "smarts": "[c:1]([OH1])[c,n:2]>>[c:1](Cl)[c,n:2]",
     "category": "cn_co", "priority": 74, "extra": ["[Na+].[OH-]"], "cats": [], "temp_k": 373.15, "has_water": True},
    {"name": "SNAr 缺电子芳卤胺解逆拆", "smarts": "[c:1]([#7;H2,H1:3])[c,n:2]>>[c:1](Cl)[c,n:2]",
     "category": "cn_co", "priority": 72, "extra": ["N"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "Robinson 增环制稠环烯酮逆拆", "smarts": "[C:1]1[C:2](=[CH1:9][C:7](=[O:8])[CH2:6][CH2:5]1)[C:4]>>[CX4:1][C:2](=[O:8])[CX4:4].[CH2:5]=[CH1:6][C:7](=O)[CH3:9]",
     "category": "ring", "priority": 82, "extra": [], "cats": ["[Na+].[OH-]"], "temp_k": 343.15, "has_water": False},
    {"name": "McMurry 醛酮还原自偶联制对称烯逆拆", "smarts": "[#6:1][CH1:2]=[CH1:3][#6:4]>>[#6:1][CH1:2]=O.[#6:4][CH1:3]=O",
     "category": "cc", "priority": 76, "extra": ["[Zn]", "[Cl][Ti]([Cl])([Cl])[Cl]"], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "Grubbs II 闭环复分解制 6 元环烯逆拆", "smarts": "[CH1;R:1]1=[CH1;R:2][CH2;R:3][CH2;R:4][CH2;R:5][CH2;R:6]1>>[CH2]=[CH1:1][CH2:6][CH2:5][CH2:4][CH2:3][CH1:2]=[CH2]",
     "category": "ring", "priority": 74, "extra": [], "cats": ["Grubbs II"], "temp_k": 323.15, "has_water": False},
    {"name": "芳羧酸高温脱羧逆拆", "smarts": "[cH1:1]>>[c:1]C(=O)O",
     "category": "fgi", "priority": 52, "extra": [], "cats": [], "temp_k": 493.15, "has_water": False},

    # ---------- 11. 羧酸酐合理制备与二元酸热化学 ----------
    {"name": "羧酸+酰氯无水缩合制酸酐逆拆", "smarts": "[#6:1][C:2](=O)O[C:4](=O)[#6:3]>>[#6:1][C:2](=O)O.[#6:3][C:4](=O)Cl",
     "category": "cn_co", "priority": 95, "extra": [], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "芳族酸酐由芳羧酸+乙酸酐交换逆拆", "smarts": "[c:1][C:2](=O)O[C:4](=O)[c:3]>>[c:1][C:2](=O)O.[c:3][C:4](=O)O",
     "category": "cn_co", "priority": 92, "extra": ["CC(=O)OC(C)=O"], "cats": [], "temp_k": 413.15, "has_water": False},
    {"name": "高级脂肪酸酐由高级羧酸+乙酸酐交换逆拆", "smarts": "[#6;$([CX4][#6;!$(C(=O)O)][#6;!$(C(=O)O)]),$([CX4]([#6;!$(C(=O)O)])[#6;!$(C(=O)O)]),$([C;R]):1][C:2](=O)O[C:4](=O)[#6;$([CX4][#6;!$(C(=O)O)][#6;!$(C(=O)O)]),$([CX4]([#6;!$(C(=O)O)])[#6;!$(C(=O)O)]),$([C;R]):3]>>[#6:1][C:2](=O)O.[#6:3][C:4](=O)O",
     "category": "cn_co", "priority": 91, "extra": ["CC(=O)OC(C)=O"], "cats": [], "temp_k": 413.15, "has_water": False},
    {"name": "1,4-二元酸热自脱水制五元环酸酐逆拆", "smarts": "[C:1]1(=O)[CX4:2][CX4:3][C:4](=O)O1>>[C:1](=O)(O)[CX4:2][CX4:3][C:4](=O)O",
     "category": "ring", "priority": 95, "extra": [], "cats": [], "temp_k": 473.15, "has_water": False},
    {"name": "1,5-二元酸热自脱水制六元环酸酐逆拆", "smarts": "[C:1]1(=O)[CX4:2][CX4:3][CX4:5][C:4](=O)O1>>[C:1](=O)(O)[CX4:2][CX4:3][CX4:5][C:4](=O)O",
     "category": "ring", "priority": 95, "extra": [], "cats": [], "temp_k": 473.15, "has_water": False},
    {"name": "邻苯二甲酸类热自脱水制苯酐逆拆", "smarts": "[c:3]12[c:4]([c:8][c:9][c:10][c:11]1)[C:5](=O)O[C:1]2(=O)>>[c:3]1([C:1](=O)O)[c:4]([C:5](=O)O)[c:8][c:9][c:10][c:11]1",
     "category": "ring", "priority": 95, "extra": [], "cats": [], "temp_k": 483.15, "has_water": False},
    {"name": "顺丁烯二酸热自脱水制马来酸酐逆拆", "smarts": "[C:1]1(=O)[C:2]=[C:3][C:4](=O)O1>>[C:1](=O)(O)/[C:2]=[C:3]\\[C:4](=O)O",
     "category": "ring", "priority": 94, "extra": [], "cats": [], "temp_k": 463.15, "has_water": False},
    {"name": "Blanc-Ruzicka 1,6-二元酸脱羧关环制环戊酮逆拆", "smarts": "O=C1[CX4:1][CX4:2][CX4:3][CX4:4]1>>O=C(O)[CX4:1][CX4:2][CX4:3][CX4:4]C(=O)O",
     "category": "ring", "priority": 91, "extra": [], "cats": [], "temp_k": 573.15, "has_water": False},
    {"name": "Blanc-Ruzicka 1,7-二元酸脱羧关环制环己酮逆拆", "smarts": "O=C1[CX4:1][CX4:2][CX4:3][CX4:4][CX4:5]1>>O=C(O)[CX4:1][CX4:2][CX4:3][CX4:4][CX4:5]C(=O)O",
     "category": "ring", "priority": 91, "extra": [], "cats": [], "temp_k": 573.15, "has_water": False},
    {"name": "草酸加热热脱羧制甲酸逆拆", "smarts": "O=CO>>O=C(O)C(=O)O",
     "category": "fgi", "priority": 72, "extra": [], "cats": [], "temp_k": 463.15, "has_water": False},

    # ---------- 12. 经典重排机理逆拆 (rearr) ----------
    {"name": "Beckmann 环酮肟扩环重排制内酰胺逆拆", "smarts": "[#6;R:1](=O)[NH1;R:4][CX4;R:2][#6:3]>>[#6:1](=[N:4]O)[C:2][#6:3]",
     "category": "rearr", "priority": 92, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 393.15, "has_water": False},
    {"name": "Beckmann 开链酮肟重排制酰胺逆拆", "smarts": "[#6:1][C;!R:2](=O)[NH1:3][#6:4]>>[#6:1][C:2](=[N:3]O)[#6:4]",
     "category": "rearr", "priority": 84, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 393.15, "has_water": False},
    {"name": "Schmidt 环酮叠氮扩环重排制内酰胺逆拆", "smarts": "[#6;R:1](=O)[NH1;R][CX4;R:2][#6:3]>>[#6:1](=O)[C:2][#6:3]",
     "category": "rearr", "priority": 88, "extra": ["[N-]=[N+]=[N-].[Na+]", "Cl"], "cats": ["O=S(=O)(O)O"], "temp_k": 323.15, "has_water": False},
    {"name": "Pinacol 邻二醇酸催化重排制酮逆拆", "smarts": "[#6:1][C:2]([#6:3])([#6:6])[C:5](=O)[#6:7]>>[#6:1][C:2]([#6:3])(O)[C:5]([#6:6])([#6:7])O",
     "category": "rearr", "priority": 88, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 383.15, "has_water": False},
    {"name": "Pinacol 自由基偶联制邻二醇逆拆 (Mg/HCl)", "smarts": "[#6:1][C:2](O)([#6:3])[C:5](O)([#6:6])[#6:4]>>[#6:1][C:2](=O)[#6:3].[#6:4][C:5](=O)[#6:6]",
     "category": "cc", "priority": 86, "extra": ["[Mg]", "Cl"], "cats": [], "temp_k": 323.15, "has_water": False},
    {"name": "Hofmann 伯酰胺降解重排制降碳伯胺逆拆", "smarts": "[#6:1][NH2:3]>>[#6:1]C(=O)[NH2:3]",
     "category": "rearr", "priority": 84, "extra": ["BrBr", "[Na+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": True},
    {"name": "Curtius 酰基叠氮重排制异氰酸酯逆拆", "smarts": "[#6:1][N:3]=C=O>>[#6:1]C(=O)[N:3]=[N+]=[N-]",
     "category": "rearr", "priority": 90, "extra": [], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "Curtius 酰基叠氮重排水解制降碳伯胺逆拆", "smarts": "[#6:1][NH2:3]>>[#6:1]C(=O)[N:3]=[N+]=[N-]",
     "category": "rearr", "priority": 86, "extra": ["O"], "cats": [], "temp_k": 373.15, "has_water": True},
    {"name": "酰氯+NaN3 制备酰基叠氮逆拆", "smarts": "[#6:1][C:2](=O)N=[N+]=[N-]>>[#6:1][C:2](=O)Cl",
     "category": "cn_co", "priority": 88, "extra": ["[N-]=[N+]=[N-].[Na+]"], "cats": [], "temp_k": 293.15, "has_water": False},
    {"name": "Favorskii α-氯代环酮缩环制环羧酸逆拆 (2步)", "smarts": "[C;R:1](C(=O)O)[C;R:3]>>[C:1](=O)C(Cl)[C:3]",
     "category": "rearr", "priority": 92, "extra": ["[Na+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": False,
     "two_step": {"s2_extra": ["Cl"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "Favorskii α-溴代环酮缩环制环羧酸逆拆 (2步)", "smarts": "[C;R:1](C(=O)O)[C;R:3]>>[C:1](=O)C(Br)[C:3]",
     "category": "rearr", "priority": 90, "extra": ["[Na+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": False,
     "two_step": {"s2_extra": ["Cl"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "酮酸催化 α-氯代逆拆 (Cl2)", "smarts": "[#6:1][C:2](=O)[CX4:3]Cl>>[#6:1][C:2](=O)[CX4:3]",
     "category": "fgi", "priority": 82, "extra": ["ClCl"], "cats": ["Cl"], "temp_k": 313.15, "has_water": False},
    {"name": "酮酸催化 α-溴代逆拆 (Br2)", "smarts": "[#6:1][C:2](=O)[CX4:3]Br>>[#6:1][C:2](=O)[CX4:3]",
     "category": "fgi", "priority": 82, "extra": ["BrBr"], "cats": ["Cl"], "temp_k": 313.15, "has_water": False},
    {"name": "Benzilic acid 二苯羟乙酸重排逆拆 (2步)", "smarts": "[#6:1][C:2]([#6:4])(O)[C:3](=O)O>>[#6:1][C:2](=O)[C:3](=O)[#6:4]",
     "category": "rearr", "priority": 94, "extra": ["[Na+].[OH-]"], "cats": [], "temp_k": 383.15, "has_water": False,
     "two_step": {"s2_extra": ["Cl"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    {"name": "苯偶姻氧化制苯偶酰 (1,2-二芳酮) 逆拆", "smarts": "[c:1][C:2](=O)[C:3](=O)[c:4]>>[c:1][C:2](=O)[CH1:3](O)[c:4]",
     "category": "fgi", "priority": 88, "extra": ["O=O"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "芳醛安息香缩合制苯偶姻逆拆", "smarts": "[c:1][C:2](=O)[CH1:3](O)[c:4]>>[c:1][CH1:2]=O.[c:4][CH1:3]=O",
     "category": "cc", "priority": 88, "extra": [], "cats": ["[C-]#N.[Na+]"], "temp_k": 353.15, "has_water": False},
    {"name": "Fries 酚酯重排制对羟基芳酮逆拆", "smarts": "[c:4]1([OH1:3])[c:5][c:6][c:7]([C:2](=O)[#6:1])[c:8][c:9]1>>[c:4]1([O:3][C:2](=O)[#6:1])[c:5][c:6][cH1:7][c:8][c:9]1",
     "category": "rearr", "priority": 84, "extra": [], "cats": ["AlCl3"], "temp_k": 413.15, "has_water": False},
    {"name": "Claisen 烯丙基芳醚 [3,3]-σ 重排制邻烯丙基酚逆拆", "smarts": "[c:1]1([OH1:7])[c:2]([CH2:10][CH1:9]=[CH2:8])[c:3][c:4][c:5][c:6]1>>[c:1]1([O:7][CH2:8][CH1:9]=[CH2:10])[cH1:2][c:3][c:4][c:5][c:6]1",
     "category": "rearr", "priority": 94, "extra": [], "cats": [], "temp_k": 483.15, "has_water": False},
    {"name": "Oxy-Cope [3,3]-σ 重排逆拆", "smarts": "O=[CH1:3][CH2:2][CH2:1][CH2:6][CH1:5]=[CH2:4]>>[CH2:1]=[CH1:2][CH1:3](O)[CH2:4][CH1:5]=[CH2:6]",
     "category": "rearr", "priority": 88, "extra": [], "cats": ["[K+].[OH-]"], "temp_k": 373.15, "has_water": False},
    {"name": "Fischer 吲哚 [3,3]-重排闭环逆拆 (苯腙)", "smarts": "[c:1]12[nH:7][c:9]([#6:10])[c:11][c:2]1[c:3][c:4][c:5][c:6]2>>[c:1]1([NH1:7]N=[C:9]([#6:10])[CH2:11])[cH1:2][c:3][c:4][c:5][c:6]1",
     "category": "rearr", "priority": 90, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 383.15, "has_water": False},
    {"name": "Fischer 吲哚一锅逆拆 (苯肼+酮)", "smarts": "[c:1]12[nH:7][c:10]([#6:9])[c:11][c:2]1[c:3][c:4][c:5][c:6]2>>[c:1]1([NH1:7]N)[cH1:2][c:3][c:4][c:5][c:6]1.[#6:9][C:10](=O)[CH2:11]",
     "category": "rearr", "priority": 92, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 383.15, "has_water": False},
    {"name": "酮+苯肼缩合制苯腙逆拆", "smarts": "[#6:1][C:2]([#6,#1:3])=[N:6][NH1:5][c:4]>>[#6:1][C:2](=O)[#6,#1:3].[c:4][NH1:5][NH2:6]",
     "category": "cn_co", "priority": 84, "extra": [], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "Ciamician-Dennstedt 吡咯扩环重排制 3-氯吡啶逆拆", "smarts": "[nH0:1]1[c:2][c:3][c:4]c(Cl)[c:5]1>>[nH1:1]1[c:2][c:3][c:4][c:5]1",
     "category": "rearr", "priority": 94, "extra": ["ClC(Cl)Cl", "[Na+].[OH-]"], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "Tiffeneau-Demjanov 扩环重排制环酮逆拆", "smarts": "[C;R:1](=O)[CH2;R][CX4;R:2]>>[C:1](O)(CN)[C:2]",
     "category": "rearr", "priority": 90, "extra": ["O=N[O-].[Na+]", "Cl"], "cats": [], "temp_k": 293.15, "has_water": False},
    {"name": "Dienone-Phenol 二烯酮-酚重排逆拆", "smarts": "O[c:1]1[c:2][c:3]([#6:7])[c:4]([#6:8])[c:5][c:6]1>>O=C1[CH1:2]=[CH1:3][C:4]([#6:7])([#6:8])[CH1:5]=[CH1:6]1",
     "category": "rearr", "priority": 88, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 333.15, "has_water": False},
    {"name": "Benzidine 1,2-二芳肼联苯胺重排逆拆", "smarts": "N[c:4]1[c:3][c:2][c:1]([c:7]2[c:8][c:9][c:10](N)[c:11][c:12]2)[c:6][c:5]1>>[c:1]1(NN[c:7]2[cH1:8][cH1:9][cH1:10][cH1:11][cH1:12]2)[cH1:2][cH1:3][cH1:4][cH1:5][cH1:6]1",
     "category": "rearr", "priority": 94, "extra": [], "cats": ["Cl"], "temp_k": 333.15, "has_water": False},
    {"name": "偶氮苯 Zn/HCl 还原制 1,2-二芳肼逆拆", "smarts": "[c:1][NH1:2][NH1:3][c:4]>>[c:1][N:2]=[N:3][c:4]",
     "category": "fgi", "priority": 90, "extra": ["[Zn]", "Cl"], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "硝基芳烃还原偶联制偶氮苯逆拆", "smarts": "[c:1]N=N[c:2]>>[c:1][N+](=O)[O-].[c:2][N+](=O)[O-]",
     "category": "cn_co", "priority": 90, "extra": ["[H][H]"], "cats": ["[Na+].[OH-]"], "temp_k": 373.15, "has_water": False},
    {"name": "Arndt-Eistert α-重氮酮 Wolff 水解增碳制羧酸逆拆", "smarts": "[#6:1][CH2:3][C:2](=O)O>>[#6:1][C:2](=O)[CH1:3]=[N+]=[N-]",
     "category": "rearr", "priority": 78, "extra": ["O"], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "Arndt-Eistert α-重氮酮 Wolff 醇解增碳制酯逆拆", "smarts": "[#6:1][CH2:3][C:2](=O)[O:4][#6:5]>>[#6:1][C:2](=O)[CH1:3]=[N+]=[N-].[OH1:4][#6:5]",
     "category": "rearr", "priority": 78, "extra": [], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "酰氯+重氮甲烷制 α-重氮酮逆拆", "smarts": "[#6:1][C:2](=O)[CH1]=[N+]=[N-]>>[#6:1][C:2](=O)Cl",
     "category": "cc", "priority": 86, "extra": ["C=[N+]=[N-]"], "cats": [], "temp_k": 288.15, "has_water": False},
    {"name": "Sommelet-Hauser [2,3]-亲电重排逆拆", "smarts": "[c:1]1([CH2:2]N([CH3:5])[CH3:6])[c:7]([CH3:4])[c:8][c:9][c:10][c:11]1>>([c:1]1([CH2:2][N+]([CH3:4])([CH3:5])[CH3:6])[cH1:7][c:8][c:9][c:10][c:11]1.[Br-])",
     "category": "rearr", "priority": 84, "extra": ["[NH2-].[Na+]"], "cats": [], "temp_k": 273.15, "has_water": False},
    {"name": "Stevens [1,2]-亲电重排逆拆", "smarts": "[c:1][CH1:2]([CH3:4])N([CH3:5])[CH3:6]>>([c:1][CH2:2][N+]([CH3:4])([CH3:5])[CH3:6].[Br-])",
     "category": "rearr", "priority": 82, "extra": ["[Li][CH2]CCC"], "cats": [], "temp_k": 293.15, "has_water": False},
    {"name": "Brook α-硅甲醇重排制硅醚逆拆", "smarts": "[#6:1][CH2:2][O:3][Si:4](C)(C)C>>[#6:1][CH1:2]([OH1:3])[Si:4](C)(C)C",
     "category": "rearr", "priority": 82, "extra": [], "cats": ["[Na+].[H-]"], "temp_k": 298.15, "has_water": False},

    # ---------- 13. 经典成环方式与 Haworth / 蒽醌长线逆拆 (ring) ----------
    {"name": "芳环+丁二酸酐 FC 酰基化逆拆 (Haworth)", "smarts": "[c:1]C(=O)CCC(=O)O>>[cH1:1].O=C1CCC(=O)O1",
     "category": "ring", "priority": 94, "extra": [], "cats": ["AlCl3"], "temp_k": 323.15, "has_water": False},
    {"name": "芳环+邻苯二甲酸酐 FC 酰基化逆拆 (蒽醌)", "smarts": "[c:1]C(=O)c2ccccc2C(=O)O>>[cH1:1].O=C1OC(=O)c2ccccc12",
     "category": "ring", "priority": 94, "extra": [], "cats": ["AlCl3"], "temp_k": 333.15, "has_water": False},
    {"name": "2-苯甲酰基苯甲酸闭环制 9,10-蒽醌逆拆", "smarts": "O=C1[c:1]2[c:2]([c:3][c:4][c:5][c:6]2)C(=O)[c:9]2[c:10]1[c:11][c:12][c:13][c:14]2>>[c:1]1(C(=O)O)[c:2](C(=O)[c:9]2[cH1:10][c:11][c:12][c:13][c:14]2)[c:3][c:4][c:5][c:6]1",
     "category": "ring", "priority": 95, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 413.15, "has_water": False},
    {"name": "4-芳基丁酰氯分子内 FC 闭环制 1-四氢萘酮逆拆", "smarts": "O=C1[CH2:1][CH2:2][CH2:3][c:4]2[c:5]1[c:6][c:7][c:8][c:9]2>>O=C(Cl)[CH2:1][CH2:2][CH2:3][c:4]1[cH1:5][c:6][c:7][c:8][c:9]1",
     "category": "ring", "priority": 94, "extra": [], "cats": ["AlCl3"], "temp_k": 313.15, "has_water": False},
    {"name": "3-芳基丙酰氯分子内 FC 闭环制 1-茚满酮逆拆", "smarts": "O=C1[CH2:1][CH2:2][c:4]2[c:5]1[c:6][c:7][c:8][c:9]2>>O=C(Cl)[CH2:1][CH2:2][c:4]1[cH1:5][c:6][c:7][c:8][c:9]1",
     "category": "ring", "priority": 94, "extra": [], "cats": ["AlCl3"], "temp_k": 313.15, "has_water": False},
    {"name": "1-四氢萘醇脱水制 1,2-二氢萘逆拆", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:7]=[CH1:8][CH2:9][CH2:10]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:7](O)[CH2:8][CH2:9][CH2:10]2",
     "category": "fgi", "priority": 88, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 383.15, "has_water": False},
    {"name": "1,2-二氢萘脱氢芳构化制萘逆拆", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[cH1:7][cH1:8][cH1:9][cH1:10]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:7]=[CH1:8][CH2:9][CH2:10]2",
     "category": "fgi", "priority": 86, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "Dieckmann 1,6-二酯关环制 5 元 β-酮酸酯逆拆", "smarts": "[C:1]1[C:6][C:7][C:9](C(=O)[O:12][#6:13])[C:2]1=O>>[C:1](C(=O)OCC)[C:6][C:7][CH2:9]C(=O)[O:12][#6:13]",
     "category": "ring", "priority": 92, "extra": [], "cats": ["[Na+].[O-]CC"], "temp_k": 363.15, "has_water": False},
    {"name": "Dieckmann 1,7-二酯关环制 6 元 β-酮酸酯逆拆", "smarts": "[C:1]1[C:6][C:7][C:8][C:9](C(=O)[O:12][#6:13])[C:2]1=O>>[C:1](C(=O)OCC)[C:6][C:7][C:8][CH2:9]C(=O)[O:12][#6:13]",
     "category": "ring", "priority": 92, "extra": [], "cats": ["[Na+].[O-]CC"], "temp_k": 363.15, "has_water": False},
    {"name": "Nazarov 二乙烯基酮 4π 电环化制 2-环戊烯酮逆拆", "smarts": "[C:3]1(=O)[CH2:2][CH2:1][CH1:5]=[CH1:4]1>>[CH2:1]=[CH1:2][C:3](=O)[CH1:4]=[CH2:5]",
     "category": "ring", "priority": 90, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 333.15, "has_water": False},
    {"name": "1,4-二酮分子内羟醛缩合制 2-环戊烯酮逆拆", "smarts": "[#6:1][C:2]1=[CH1:6][C:5](=O)[CH2:4][CH2:3]1>>[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[CH3:6]",
     "category": "ring", "priority": 90, "extra": [], "cats": ["[Na+].[OH-]"], "temp_k": 363.15, "has_water": False},
    {"name": "1,5-二酮分子内羟醛缩合制 2-环己烯酮逆拆", "smarts": "[#6:1][C:2]1=[CH1:6][C:5](=O)[CH2:7][CH2:4][CH2:3]1>>[#6:1][C:2](=O)[CH2:3][CH2:4][CH2:7][C:5](=O)[CH3:6]",
     "category": "ring", "priority": 90, "extra": [], "cats": ["[Na+].[OH-]"], "temp_k": 363.15, "has_water": False},
    {"name": "Acyloin 1,6-二酯还原关环制 2-羟基环己酮逆拆", "smarts": "O=C1[CH2:1][CH2:2][CH2:3][CH2:4][CH1]1O>>CCOC(=O)[CH2:1][CH2:2][CH2:3][CH2:4]C(=O)OCC",
     "category": "ring", "priority": 88, "extra": ["[Na]", "Cl"], "cats": [], "temp_k": 373.15, "has_water": False},
    {"name": "Acyloin 1,5-二酯还原关环制 2-羟基环戊酮逆拆", "smarts": "O=C1[CH2:1][CH2:2][CH2:3][CH1]1O>>CCOC(=O)[CH2:1][CH2:2][CH2:3]C(=O)OCC",
     "category": "ring", "priority": 88, "extra": ["[Na]", "Cl"], "cats": [], "temp_k": 373.15, "has_water": False},
    {"name": "Paal-Knorr 1,4-二酮制呋喃逆拆", "smarts": "[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[o]1>>[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6]",
     "category": "ring", "priority": 94, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "Paal-Knorr 1,4-二酮制噻吩逆拆", "smarts": "[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[s]1>>[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6]",
     "category": "ring", "priority": 94, "extra": ["S"], "cats": ["O=S(=O)(O)O"], "temp_k": 373.15, "has_water": False},
    {"name": "Paal-Knorr 1,4-二酮制 NH-吡咯逆拆", "smarts": "[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[nH]1>>[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6]",
     "category": "ring", "priority": 94, "extra": ["N"], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "Paal-Knorr 1,4-二酮+伯胺制 N-取代吡咯逆拆", "smarts": "[#6:1][c:2]1[cH1:3][cH1:4][c:5]([#6:6])[n:7]([#6:8])1>>[#6:1][C:2](=O)[CH2:3][CH2:4][C:5](=O)[#6:6].[NH2:7][#6:8]",
     "category": "ring", "priority": 92, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "Knorr 1,3-二酮+芳肼制 1-芳基吡唑逆拆", "smarts": "[#6:1][c:2]1[c:3][c:4]([#6:5])[n:7]([c:6])[n:8]1>>[#6:1][C:2](=O)[CH2:3][C:4](=O)[#6:5].[c:6][NH1:7][NH2:8]",
     "category": "ring", "priority": 90, "extra": [], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "1,3-二酮+羟胺制异噁唑逆拆", "smarts": "[#6:1][c:2]1[c:3][c:4]([#6:5])on1>>[#6:1][C:2](=O)[CH2:3][C:4](=O)[#6:5]",
     "category": "ring", "priority": 90, "extra": ["NO"], "cats": [], "temp_k": 343.15, "has_water": False},
    {"name": "邻氨基苯酚+羧酸制苯并噁唑逆拆", "smarts": "[c:1]12[n:7][c:10]([#6:9])[o:8][c:2]1[c:3][c:4][c:5][c:6]2>>[c:1]1([NH2:7])[c:2]([OH1:8])[c:3][c:4][c:5][c:6]1.[#6:9][C:10](=O)O",
     "category": "ring", "priority": 90, "extra": [], "cats": ["Cl"], "temp_k": 393.15, "has_water": False},
    {"name": "Pechmann 酚+β-酮酸酯制香豆素逆拆", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[c:9]([#6:8])[cH1:10][c:11](=O)[o:7]2>>[c:1]1([OH1:7])[cH1:2][c:3][c:4][c:5][c:6]1.[#6:8][C:9](=O)[CH2:10][C:11](=O)OCC",
     "category": "ring", "priority": 95, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 333.15, "has_water": False},
    {"name": "Skraup 芳胺+丙烯醛制喹啉逆拆", "smarts": "[c:1]12[n:7][cH1:8][cH1:9][cH1:10][c:2]1[c:3][c:4][c:5][c:6]2>>[c:1]1([NH2:7])[cH1:2][c:3][c:4][c:5][c:6]1.[CH2:8]=[CH1:9][CH1:10]=O",
     "category": "ring", "priority": 92, "extra": ["O=O"], "cats": ["O=S(=O)(O)O"], "temp_k": 413.15, "has_water": False},
    {"name": "Bischler-Napieralski 异喹啉关环逆拆", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[C:10]([#6:11])=[N:9][CH2:8][CH2:7]2>>[c:1]1([CH2:7][CH2:8][NH1:9][C:10](=O)[#6:11])[cH1:2][c:3][c:4][c:5][c:6]1",
     "category": "ring", "priority": 94, "extra": ["O=P(Cl)(Cl)Cl"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "3,4-二氢异喹啉脱氢芳构化制异喹啉逆拆", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[c:10]([#6:11])[n:9][cH1:8][cH1:7]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[C:10]([#6:11])=[N:9][CH2:8][CH2:7]2",
     "category": "fgi", "priority": 90, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "Pictet-Spengler 四氢异喹啉关环逆拆", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:11]([#6,#1:10])[NH1:9][CH2:8][CH2:7]2>>[c:1]1([CH2:7][CH2:8][NH2:9])[cH1:2][c:3][c:4][c:5][c:6]1.[#6,#1:10][CH1:11]=O",
     "category": "ring", "priority": 92, "extra": [], "cats": ["Cl"], "temp_k": 363.15, "has_water": False},
    {"name": "Biginelli 芳醛+乙酰乙酸乙酯+尿素制二氢嘧啶酮逆拆", "smarts": "CCOC(=O)C1=C([CH3:5])NC(=O)N[CH1:2]1[c:1]>>[c:1][CH1:2]=O.CCOC(=O)C[C:4](=O)[CH3:5]",
     "category": "ring", "priority": 94, "extra": ["NC(N)=O"], "cats": ["Cl"], "temp_k": 363.15, "has_water": False},
    {"name": "Hantzsch 1,4-二氢吡啶多组分逆拆", "smarts": "CCOC(=O)C1=C(C)NC(C)=C(C(=O)OCC)[CH1:2]1[#6:1]>>[#6:1][CH1:2]=O",
     "category": "ring", "priority": 92, "extra": ["CCOC(=O)CC(C)=O", "N"], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "Hantzsch α-溴代酮+硫脲制 2-氨基噻唑逆拆", "smarts": "[#6:1][c:2]1[c:3]sc(N)n1>>[#6:1][C:2](=O)[CH2:3]Br",
     "category": "ring", "priority": 90, "extra": ["NC(N)=S"], "cats": [], "temp_k": 353.15, "has_water": False},
    {"name": "Pauson-Khand [2+2+1] 制 2-环戊烯酮逆拆", "smarts": "O=C1[C:2]([#6:1])=[CH1:3][CH1:5]([#6:4])[CH2:6]1>>[#6:1][C:2]#[CH1:3].[#6:4][CH1:5]=[CH2:6]",
     "category": "ring", "priority": 86, "extra": ["[C-]#[O+]"], "cats": [], "temp_k": 373.15, "has_water": False},
    {"name": "Corey-Chaykovsky α,β-不饱和酮环丙烷化逆拆", "smarts": "[#6:1][CH1:2]1[CH2][CH1:3]1[C:4](=O)[#6:5]>>[#6:1][CH1:2]=[CH1:3][C:4](=O)[#6:5]",
     "category": "ring", "priority": 90, "extra": ["C[S+](C)C.[I-]", "[Na+].[H-]"], "cats": [], "temp_k": 303.15, "has_water": False},
    {"name": "Grubbs II 闭环复分解制 5 元环烯逆拆", "smarts": "[CH1;R:1]1=[CH1;R:2][CH2;R:3][CH2;R:4][CH2;R:5]1>>[CH2]=[CH1:1][CH2:5][CH2:4][CH2:3][CH1:2]=[CH2]",
     "category": "ring", "priority": 78, "extra": [], "cats": ["Grubbs II"], "temp_k": 323.15, "has_water": False},
    {"name": "杂芳呋喃 Diels-Alder [4+2] 逆拆", "smarts": "[C:1]12[C:2]=[C:3][C:4]([O:5]1)[C:7][C:6]2>>[cH1:1]1[cH1:2][cH1:3][cH1:4][o:5]1.[C:6]=[C:7]",
     "category": "ring", "priority": 88, "extra": [], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "开链二烯+炔 Diels-Alder [4+2] 逆拆", "smarts": "[#6;R:1]1=[#6;R:2][#6;R:3][#6;R:4]=[#6;R:5][#6;R:6]1>>[#6:1]=[#6:6]-[#6:5]=[#6:4].[#6:2]#[#6:3]",
     "category": "ring", "priority": 84, "extra": [], "cats": [], "temp_k": 363.15, "has_water": False},
    {"name": "[2+2] 光化学环加成制环丁烷逆拆", "smarts": "[CX4;R:1]1[CX4;R:2][CX4;R:4][CX4;R:3]1>>[C:1]=[C:2].[C:3]=[C:4]",
     "category": "ring", "priority": 78, "extra": [], "cats": ["hv"], "temp_k": 303.15, "has_water": False},
    {"name": "γ-羟基酸分子内酯化制 5 元内酯逆拆", "smarts": "[CX3;R:1]1(=O)[O;R:5][CX4;R:4][CX4;R:3][CX4;R:2]1>>O=[C:1](O)[C:2][C:3][C:4][OH1:5]",
     "category": "ring", "priority": 86, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "δ-羟基酸分子内酯化制 6 元内酯逆拆", "smarts": "[CX3;R:1]1(=O)[O;R:6][CX4;R:5][CX4;R:4][CX4;R:3][CX4;R:2]1>>O=[C:1](O)[C:2][C:3][C:4][C:5][OH1:6]",
     "category": "ring", "priority": 86, "extra": [], "cats": ["O=S(=O)(O)O"], "temp_k": 363.15, "has_water": False},
    {"name": "γ-氨基酸分子内酰胺化制 5 元内酰胺逆拆", "smarts": "[CX3;R:1]1(=O)[NH1;R:5][CX4;R:4][CX4;R:3][CX4;R:2]1>>O=[C:1](O)[C:2][C:3][C:4][NH2:5]",
     "category": "ring", "priority": 84, "extra": [], "cats": [], "temp_k": 423.15, "has_water": False},
    {"name": "δ-氨基酸分子内酰胺化制 6 元内酰胺逆拆", "smarts": "[CX3;R:1]1(=O)[NH1;R:6][CX4;R:5][CX4;R:4][CX4;R:3][CX4;R:2]1>>O=[C:1](O)[C:2][C:3][C:4][C:5][NH2:6]",
     "category": "ring", "priority": 84, "extra": [], "cats": [], "temp_k": 423.15, "has_water": False},
    {"name": "Ziegler-Hafner 薁 10π 电环化逆拆", "smarts": "c1cccc2cccc12>>CNC=CC=CC=C1C=CC=C1",
     "category": "ring", "priority": 94, "extra": [], "cats": [], "temp_k": 473.15, "has_water": False},
    {"name": "环丙烷卤醇/羟基腈 1-(氨甲基)环烷醇由氰醇 LAH 还原逆拆", "smarts": "[CX4;R:1]([OH1:2])[CH2:3][NH2:4]>>[C:1]([OH1:2])[C:3]#[N:4]",
     "category": "fgi", "priority": 84, "extra": ["[AlH4-].[Li+]"], "cats": [], "temp_k": 313.15, "has_water": False,
     "two_step": {"s2_extra": ["O"], "s2_cats": [], "s2_temp_k": 298.15, "s2_water": True}},
    # ---------- 14. v45 经典反应补全（邻/对苯二酚、萘酚、苯醌、酰亚胺、苯肼、未取代异喹啉、香兰素） ----------
    {"name": "Dakin 邻羟基芳醛氧化制邻苯二酚逆拆", "smarts": "[c:1]([OH1])[c:2]([OH1])>>[c:1]([OH1])[c:2]([CH1]=O)",
     "category": "fgi", "priority": 94, "extra": ["OO", "[Na+].[OH-]"], "cats": [], "temp_k": 323.15, "has_water": True},
    {"name": "Dakin 对羟基芳醛氧化制对苯二酚逆拆", "smarts": "[c:1]1([OH1])[c:2][c:3][c:4]([OH1])[c:5][c:6]1>>[c:1]1([OH1])[c:2][c:3][c:4]([CH1]=O)[c:5][c:6]1",
     "category": "fgi", "priority": 94, "extra": ["OO", "[Na+].[OH-]"], "cats": [], "temp_k": 323.15, "has_water": True},
    {"name": "苯酚 H2O2 催化直接羟化制邻苯二酚逆拆", "smarts": "[c:1]([OH1])[c:2]([OH1])>>[c:1]([OH1])[cH1:2]",
     "category": "fgi", "priority": 82, "extra": ["OO"], "cats": ["FeSO4"], "temp_k": 333.15, "has_water": True},
    {"name": "芳磺酸 NaOH 高温碱熔制酚逆拆", "smarts": "[c:1][OH1]>>[c:1]S(=O)(=O)O",
     "category": "fgi", "priority": 88, "extra": ["[Na+].[OH-]"], "cats": [], "temp_k": 543.15, "has_water": False},
    {"name": "对苯二酚空气氧化制对苯醌逆拆", "smarts": "O=[C:1]1[CH1:2]=[CH1:3][C:4](=O)[CH1:5]=[CH1:6]1>>[c:1]1([OH1])[c:2][c:3][c:4]([OH1])[c:5][c:6]1",
     "category": "fgi", "priority": 92, "extra": ["O=O"], "cats": [], "temp_k": 333.15, "has_water": False},
    {"name": "对苯醌 Pd/C 还原制对苯二酚逆拆", "smarts": "[c:1]1([OH1])[c:2][c:3][c:4]([OH1])[c:5][c:6]1>>O=[C:1]1[CH1:2]=[CH1:3][C:4](=O)[CH1:5]=[CH1:6]1",
     "category": "fgi", "priority": 80, "extra": ["[H][H]"], "cats": ["Pd/C"], "temp_k": 313.15, "has_water": False},
    {"name": "环状酸酐+氨气制芳环酰亚胺逆拆", "smarts": "[C:1]1(=O)[NH1][C:2](=O)[c:3][c:4]1>>[C:1]1(=O)[O][C:2](=O)[c:3][c:4]1",
     "category": "ring", "priority": 94, "extra": ["N"], "cats": [], "temp_k": 443.15, "has_water": False},
    {"name": "环状酸酐+氨气制脂肪酰亚胺逆拆", "smarts": "[C:1]1(=O)[NH1][C:2](=O)[CX4:3][CX4:4]1>>[C:1]1(=O)[O][C:2](=O)[CX4:3][CX4:4]1",
     "category": "ring", "priority": 92, "extra": ["N"], "cats": [], "temp_k": 443.15, "has_water": False},
    {"name": "芳基重氮盐 Zn/HCl 还原制芳肼逆拆", "smarts": "[c:1]NN>>([c:1][N+]#N.[Cl-])",
     "category": "fgi", "priority": 92, "extra": ["[Zn]", "Cl"], "cats": [], "temp_k": 278.15, "has_water": True},
    {"name": "甲酰胺由伯/仲胺+甲酸缩合逆拆", "smarts": "[#7;H1,H0:1][CH1]=O>>[#7:1]",
     "category": "cn_co", "priority": 88, "extra": ["O=CO"], "cats": [], "temp_k": 373.15, "has_water": False},
    {"name": "Bischler-Napieralski 异喹啉关环逆拆 (C1=H)", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:10]=[N:9][CH2:8][CH2:7]2>>[c:1]1([CH2:7][CH2:8][NH1:9][CH1:10]=O)[cH1:2][c:3][c:4][c:5][c:6]1",
     "category": "ring", "priority": 94, "extra": ["O=P(Cl)(Cl)Cl"], "cats": [], "temp_k": 383.15, "has_water": False},
    {"name": "3,4-二氢异喹啉脱氢芳构化制异喹啉逆拆 (C1=H)", "smarts": "[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[cH1:10][n:9][cH1:8][cH1:7]2>>[c:1]12[c:2]([c:3][c:4][c:5][c:6]1)[CH1:10]=[N:9][CH2:8][CH2:7]2",
     "category": "fgi", "priority": 92, "extra": [], "cats": ["Pd/C"], "temp_k": 473.15, "has_water": False},
    {"name": "Reimer-Tiemann 酚对位甲酰化断键 (香兰素等)", "smarts": "[c:1]1([OH1])[c:2][c:3][c:4](C=O)[c:5][c:6]1>>[c:1]1([OH1])[c:2][c:3][cH1:4][c:5][c:6]1",
     "category": "eas", "priority": 84, "extra": ["ClC(Cl)Cl", "[Na+].[OH-]"], "cats": [], "temp_k": 353.15, "has_water": False},
    # ---------- 15. v46 碳酸酯酯交换与环加成逆合成规则 ----------
    {"name": "邻二酚+碳酸二甲酯环化制邻苯二酚碳酸酯逆拆", "smarts": "[c:1]1[c:2][#8;X2:4][#6;X3](=O)[#8;X2:3]1>>[c:1]([OH1:3])[c:2]([OH1:4])",
     "category": "ring", "priority": 95, "extra": ["COC(=O)OC"], "cats": ["O=C([O-])[O-].[K+].[K+]"], "temp_k": 383.15, "has_water": False},
    {"name": "1,2-二醇+碳酸二甲酯环化制五元环状碳酸酯逆拆", "smarts": "[CX4:1]1[CX4:2][O:4][C](=O)[O:3]1>>[CX4:1]([OH1:3])[CX4:2]([OH1:4])",
     "category": "ring", "priority": 95, "extra": ["COC(=O)OC"], "cats": ["O=C([O-])[O-].[K+].[K+]"], "temp_k": 383.15, "has_water": False},
    {"name": "1,3-二醇+碳酸二甲酯环化制六元环状碳酸酯逆拆", "smarts": "[CX4:1]1[CX4:2][CX4:3][O:5][C](=O)[O:4]1>>[CX4:1]([OH1:4])[CX4:2][CX4:3]([OH1:5])",
     "category": "ring", "priority": 94, "extra": ["COC(=O)OC"], "cats": ["O=C([O-])[O-].[K+].[K+]"], "temp_k": 383.15, "has_water": False},
    {"name": "开链碳酸酯由甲基混合碳酸酯+醇/酚酯交换逆拆", "smarts": "[#6;!$([CH3]);!$(C=O):1][O;!R:2][C;!R:3](=[O:4])[O;!R:5][#6;!$([CH3]);!$(C=O):6]>>[#6:1][O:2][C:3](=[O:4])OC.[#6:6][OH1:5]",
     "category": "fgi", "priority": 92, "extra": [], "cats": ["O=C([O-])[O-].[K+].[K+]"], "temp_k": 383.15, "has_water": False},
    {"name": "甲基混合碳酸酯由 DMC+醇/酚单酯交换逆拆", "smarts": "[#6;!$([CH3]);!$(C=O):1][O;!R:2][C;!R:3](=[O:4])[O;!R][CH3]>>[#6:1][OH1:2]",
     "category": "fgi", "priority": 92, "extra": ["COC(=O)OC"], "cats": ["O=C([O-])[O-].[K+].[K+]"], "temp_k": 373.15, "has_water": False},
    {"name": "五元环状碳酸酯由环氧化物+CO2 环加成逆拆", "smarts": "[CX4:1]1[CX4:2][O:3]C(=O)O1>>[CX4:1]1[CX4:2][O:3]1",
     "category": "ring", "priority": 88, "extra": ["O=C=O"], "cats": ["O=C([O-])[O-].[K+].[K+]"], "temp_k": 383.15, "has_water": False},
    # ---------- 16. v47 胡椒环 / 苯并二氧杂环逆合成规则 ----------
    {"name": "邻二酚+二氯甲烷一锅关环制 1,3-苯并二氧杂环戊烯逆拆", "smarts": "[c:1]1[c:2][O:4][CH2][O:3]1>>[c:1]([OH1:3])[c:2]([OH1:4])",
     "category": "ring", "priority": 94, "extra": ["ClCCl", "O=C([O-])[O-].[K+].[K+]"], "cats": [], "temp_k": 343.15, "has_water": False},
]


def _compile_retro_rules():
    compiled = []
    for raw in RETRO_RULES:
        if raw.get("skip_compile"):
            continue
        try:
            rxn = rdChemReactions.ReactionFromSmarts(raw["smarts"])
            if rxn is None:
                continue
            rxn.Initialize()
            norm_extra = []
            for _ex in raw.get("extra", []):
                _em = Chem.MolFromSmiles(_ex)
                norm_extra.append(_to_db_key(Chem.MolToSmiles(_em, canonical=True)) if _em is not None else _ex)
            compiled.append({
                "name": raw["name"],
                "rxn": rxn,
                "n_reactants": rxn.GetNumReactantTemplates(),
                "category": raw["category"],
                "priority": int(raw.get("priority", 70)),
                "extra": norm_extra,
                "cats": list(raw.get("cats", [])),
                "temp_k": float(raw.get("temp_k", 313.15)),
                "has_water": bool(raw.get("has_water", False)),
                "two_step": raw.get("two_step"),
                "hint_tpls": set(),
                "hint_tpls_s2": set(),
            })
        except Exception:
            continue
    return compiled


COMPILED_RETRO_RULES = _compile_retro_rules()
_RETRO_EXPAND_CACHE = {}
_RETRO_CANON_CACHE = {}
_TAUTOMER_ENUM = _rdMolStandardize.TautomerEnumerator() if _rdMolStandardize is not None else None
if _TAUTOMER_ENUM is not None:
    try:
        _TAUTOMER_ENUM.SetMaxTautomers(12)
        _TAUTOMER_ENUM.SetMaxTransforms(64)
    except Exception:
        pass
_PAT_ENAMINE_BAD = Chem.MolFromSmarts("[#7;X3;!R;!$(NC=O);!$(Nc)]-[CX3]=[CX3]")


def _retro_canon(smi, isomeric=True):
    if not smi:
        return None
    ck = (smi, bool(isomeric))
    hit = _RETRO_CANON_CACHE.get(ck)
    if hit is not None or ck in _RETRO_CANON_CACHE:
        return hit
    m = Chem.MolFromSmiles(smi)
    if m is None:
        res = None
    else:
        try:
            Chem.SanitizeMol(m)
            res = Chem.MolToSmiles(m, canonical=True, isomericSmiles=isomeric)
        except Exception:
            res = None
    if len(_RETRO_CANON_CACHE) > 50000:
        _RETRO_CANON_CACHE.clear()
    _RETRO_CANON_CACHE[ck] = res
    return res


def _is_strained_or_bad_alkene_precursor(pmol):
    """过滤烯烃加氢逆拆产生的抗 Bredt / 3-4 元笼状烯烃与无意义开链烯胺"""
    if pmol is None:
        return True
    try:
        if _PAT_ENAMINE_BAD is not None and pmol.HasSubstructMatch(_PAT_ENAMINE_BAD):
            return True
        ri = pmol.GetRingInfo()
        bond_rings = ri.BondRings()
        atom_rings = ri.AtomRings()
        for b in pmol.GetBonds():
            if b.GetBondType() != Chem.BondType.DOUBLE:
                continue
            a1, a2 = b.GetBeginAtom(), b.GetEndAtom()
            if a1.GetSymbol() != "C" or a2.GetSymbol() != "C":
                continue
            # 笼状/多环桥头双键（任一碳属于 ≥2 个环且在 ≤5 元环内）
            i1, i2 = a1.GetIdx(), a2.GetIdx()
            r1 = sum(1 for r in atom_rings if i1 in r and len(r) <= 6)
            r2 = sum(1 for r in atom_rings if i2 in r and len(r) <= 6)
            b_in_small = sum(1 for br in bond_rings if b.GetIdx() in br and len(br) <= 4)
            if (r1 >= 2 or r2 >= 2) and (r1 + r2 >= 3):
                # 排除正常芳香环/萘等（此处均为非芳双键），阻止立方烯/金刚烯/降冰片烯桥头双键
                if not b.GetIsAromatic():
                    return True
            if b_in_small >= 2:
                return True
    except Exception:
        return False
    return False


def _enumerate_retro_tautomers(target_can):
    """生成用于逆合成回退的互变异构体列表（含五元多氮环 5H/2H->1H 芳香互变）"""
    out = []
    seen = {target_can}
    m = Chem.MolFromSmiles(target_can)
    if m is None:
        return out
    # 1. 特殊处理：非芳香 5H-四唑等环内含有 1 个 CH2 与 4 个 N 的五元环（RDKit TautomerEnumerator 不自动芳构化）
    try:
        ri = m.GetRingInfo()
        for ring in ri.AtomRings():
            if len(ring) != 5:
                continue
            syms = [m.GetAtomWithIdx(i).GetSymbol() for i in ring]
            if syms.count("C") == 1 and syms.count("N") == 4 and not any(m.GetAtomWithIdx(i).GetIsAromatic() for i in ring):
                c_idx = [i for i in ring if m.GetAtomWithIdx(i).GetSymbol() == "C"][0]
                if m.GetAtomWithIdx(c_idx).GetTotalNumHs() >= 1:
                    rw = Chem.RWMol(m)
                    n_nbrs = [nb.GetIdx() for nb in rw.GetAtomWithIdx(c_idx).GetNeighbors() if nb.GetIdx() in ring]
                    if n_nbrs:
                        # 尝试将 C=N 与 [nH] 转写为标准 1H-四唑芳香环
                        for i in ring:
                            rw.GetAtomWithIdx(i).SetIsAromatic(True)
                            rw.GetAtomWithIdx(i).SetNumExplicitHs(0)
                            rw.GetAtomWithIdx(i).SetNoImplicit(False)
                        rw.GetAtomWithIdx(n_nbrs[0]).SetNumExplicitHs(1)
                        for i in range(5):
                            u, v = ring[i], ring[(i + 1) % 5]
                            b = rw.GetBondBetweenAtoms(u, v)
                            if b is not None:
                                b.SetBondType(Chem.BondType.AROMATIC)
                                b.SetIsAromatic(True)
                        try:
                            nm = rw.GetMol()
                            Chem.SanitizeMol(nm)
                            cs = Chem.MolToSmiles(nm, canonical=True)
                            if cs and cs not in seen:
                                seen.add(cs)
                                out.append(cs)
                        except Exception:
                            pass
            elif syms.count("C") == 2 and syms.count("N") == 3 and not any(m.GetAtomWithIdx(i).GetIsAromatic() for i in ring):
                # 非芳香三唑烯烃互变 -> 芳香 1H-1,2,3-三唑
                n_ring = [i for i in ring if m.GetAtomWithIdx(i).GetSymbol() == "N"]
                if n_ring:
                    rw = Chem.RWMol(m)
                    for i in ring:
                        rw.GetAtomWithIdx(i).SetIsAromatic(True)
                        rw.GetAtomWithIdx(i).SetNumExplicitHs(0)
                        rw.GetAtomWithIdx(i).SetNoImplicit(False)
                    rw.GetAtomWithIdx(n_ring[0]).SetNumExplicitHs(1)
                    for i in range(5):
                        u, v = ring[i], ring[(i + 1) % 5]
                        b = rw.GetBondBetweenAtoms(u, v)
                        if b is not None:
                            b.SetBondType(Chem.BondType.AROMATIC)
                            b.SetIsAromatic(True)
                    try:
                        nm = rw.GetMol()
                        Chem.SanitizeMol(nm)
                        cs = Chem.MolToSmiles(nm, canonical=True)
                        if cs and cs not in seen:
                            seen.add(cs)
                            out.append(cs)
                    except Exception:
                        pass
    except Exception:
        pass
    # 2. 标准 RDKit TautomerEnumerator
    if _TAUTOMER_ENUM is not None:
        try:
            canon_m = _TAUTOMER_ENUM.Canonicalize(m)
            cs = Chem.MolToSmiles(canon_m, canonical=True) if canon_m is not None else None
            if cs and cs not in seen:
                seen.add(cs)
                out.append(cs)
            for tm in _TAUTOMER_ENUM.Enumerate(m):
                ts = Chem.MolToSmiles(tm, canonical=True)
                if ts and ts not in seen:
                    seen.add(ts)
                    out.append(ts)
                    if len(out) >= 8:
                        break
        except Exception:
            pass
    return out[:8]


def _retro_build_norm_set(raw_items):
    norm = set()
    for s in raw_items:
        if not s:
            continue
        norm.add(s)
        c = _retro_canon(s)
        if c:
            norm.add(c)
            norm.add(_to_db_key(c))
        norm.add(_to_db_key(s))
    return norm


def _retro_build_norm_depth_map(raw_map):
    out = {}
    if not isinstance(raw_map, dict):
        return out
    for s, d in raw_map.items():
        try:
            dv = int(d)
        except Exception:
            continue
        for key in (s, _retro_canon(s), _to_db_key(s)):
            if key and (key not in out or dv < out[key]):
                out[key] = dv
    return out


def _retro_step_from_cand(cand):
    tpl = cand["tpl"]
    react_map = { _to_db_key(k): round(float(v), 4) for k, v in cand["react_map"].items() }
    prod_map = { _to_db_key(k): round(float(v), 4) for k, v in cand["prod_map"].items() }
    clean_name = tpl["name"].replace(" (RDKit 推演)", "").replace(" / RDKit 推演)", ")")
    return {
        "name": clean_name,
        "reactants": react_map,
        "products": prod_map,
        "catalyst": tpl["catalyst"] or "",
        "water_sensitive": bool(tpl["water_sensitive"]),
        "min_temp_k": float(tpl["min_temp_k"]),
        "max_temp_k": float(tpl["max_temp_k"]),
        "yield_ratio": float(tpl["yield_ratio"]),
        "enthalpy_kj": float(tpl["enthalpy_kj"]),
        "releases_gas": bool(tpl["releases_gas"]),
        "source": "rdkit_verified",
    }


def _retro_has_target(prod_map, target_can, target_db):
    target_flat = _retro_canon(target_can, isomeric=False)
    for pk in prod_map.keys():
        if pk == target_can or pk == target_db or _to_db_key(pk) == target_db:
            return True
        pc = _retro_canon(pk, isomeric=True)
        if pc == target_can:
            return True
        if target_flat is not None:
            pf = _retro_canon(pk, isomeric=False)
            if pf == target_flat:
                return True
    return False


def _verify_retro_step(precursors, rule, target_can, target_db):
    """把逆合成断出的前体喂回本模组真实的 predict_reactions_ranked，严格验证正向确实可行！
    使用 hint_tpls 定向先验加速 40x~80x，未命中时自动回退全量模板扫描保证零漏检。"""
    extra = rule["extra"]
    cats = rule["cats"]
    temp_k = rule["temp_k"]
    has_water = rule["has_water"]
    two_step = rule.get("two_step")
    hints1 = rule["hint_tpls"]
    hints2 = rule["hint_tpls_s2"]

    step1_inputs = []
    seen = set()
    for s in list(precursors) + list(extra):
        if s and s not in seen:
            seen.add(s)
            step1_inputs.append(s)

    if not two_step:
        if hints1:
            fast = predict_reactions_ranked(step1_inputs, cats, temp_k, has_water, max_results=6, only_tpls=hints1)
            for c in fast:
                if _retro_has_target(c["prod_map"], target_can, target_db):
                    return [_retro_step_from_cand(c)]
        cands = predict_reactions_ranked(step1_inputs, cats, temp_k, has_water, max_results=6)
        for c in cands:
            if _retro_has_target(c["prod_map"], target_can, target_db):
                hints1.add(c["tpl"]["idx"])
                return [_retro_step_from_cand(c)]
        return None

    # 严格 2 步无水反应 + 水解/酸化后处理闭环
    s2_extra = two_step.get("s2_extra", ["O"])
    s2_cats = two_step.get("s2_cats", [])
    s2_temp_k = float(two_step.get("s2_temp_k", 298.15))
    s2_water = bool(two_step.get("s2_water", True))

    def _try_cands1(cands1):
        for c1 in cands1:
            if _retro_has_target(c1["prod_map"], target_can, target_db):
                hints1.add(c1["tpl"]["idx"])
                return [_retro_step_from_cand(c1)]
            org_inters = []
            for pk in c1["prod_map"].keys():
                if pk in _RETRO_BYPRODUCT_SMIS:
                    continue
                pm = Chem.MolFromSmiles(pk)
                if pm is not None and any(a.GetSymbol() == "C" for a in pm.GetAtoms()):
                    org_inters.append(pk)
            for inter in org_inters[:2]:
                s2_inputs = [inter]
                for s in s2_extra:
                    if s not in s2_inputs:
                        s2_inputs.append(s)
                if hints2:
                    fast2 = predict_reactions_ranked(s2_inputs, s2_cats, s2_temp_k, s2_water, max_results=6, only_tpls=hints2)
                    for c2 in fast2:
                        if _retro_has_target(c2["prod_map"], target_can, target_db):
                            hints1.add(c1["tpl"]["idx"])
                            return [_retro_step_from_cand(c1), _retro_step_from_cand(c2)]
                cands2 = predict_reactions_ranked(s2_inputs, s2_cats, s2_temp_k, s2_water, max_results=6)
                for c2 in cands2:
                    if _retro_has_target(c2["prod_map"], target_can, target_db):
                        hints1.add(c1["tpl"]["idx"])
                        hints2.add(c2["tpl"]["idx"])
                        return [_retro_step_from_cand(c1), _retro_step_from_cand(c2)]
        return None

    if hints1:
        res_fast = _try_cands1(predict_reactions_ranked(step1_inputs, cats, temp_k, False, max_results=6, only_tpls=hints1))
        if res_fast:
            return res_fast
    cands1_full = predict_reactions_ranked(step1_inputs, cats, temp_k, False, max_results=6)
    if not cands1_full:
        return None
    return _try_cands1(cands1_full)


def _retro_expand_single(target_can, starting_set, db_depths):
    """对单个目标分子执行所有逆合成规则并完成正向实测验证（带缓存，支持多片段离子对）"""
    if target_can in _RETRO_EXPAND_CACHE:
        return _RETRO_EXPAND_CACHE[target_can]

    tmol = Chem.MolFromSmiles(target_can)
    if tmol is None:
        return []
    t_frags = None
    t_heavy = tmol.GetNumHeavyAtoms()
    target_db = _to_db_key(target_can)
    seen_sigs = set()
    verified = []

    for rule in COMPILED_RETRO_RULES:
        n_rt = rule["n_reactants"]
        psets = []
        try:
            if n_rt == 1:
                psets = list(rule["rxn"].RunReactants((tmol,)))
            elif n_rt == 2:
                if t_frags is None:
                    t_frags = Chem.GetMolFrags(tmol, asMols=True, sanitizeFrags=True)
                if len(t_frags) == 2:
                    psets = list(rule["rxn"].RunReactants((t_frags[0], t_frags[1])))
                    psets.extend(rule["rxn"].RunReactants((t_frags[1], t_frags[0])))
        except Exception:
            continue
        if not psets:
            continue
        is_alkene_h2 = ("催化加氢成烷烃" in rule["name"])
        is_low_value_spam = (t_heavy >= 10 and ("芳羧酸高温脱羧" in rule["name"] or is_alkene_h2))
        per_rule_cap = 1 if is_low_value_spam else 3
        rule_hits = 0
        for pset in psets:
            if rule_hits >= per_rule_cap:
                break
            precursors = []
            valid = True
            for pm in pset:
                try:
                    Chem.SanitizeMol(pm)
                    if is_alkene_h2 and _is_strained_or_bad_alkene_precursor(pm):
                        valid = False
                        break
                    psmi = Chem.MolToSmiles(pm, canonical=True)
                except Exception:
                    valid = False
                    break
                if not psmi or psmi == target_can or "*" in psmi:
                    valid = False
                    break
                if pm.GetNumHeavyAtoms() > t_heavy + 6 and psmi not in _RETRO_TRIVIAL_CO:
                    valid = False
                    break
                if psmi not in precursors:
                    precursors.append(psmi)
            if not valid or not precursors:
                continue
            # 必须至少有一个含碳有机前体
            if not any(
                (m := Chem.MolFromSmiles(p)) is not None and any(a.GetSymbol() == "C" for a in m.GetAtoms())
                for p in precursors
            ):
                continue

            sig = (rule["name"], tuple(sorted(precursors)))
            if sig in seen_sigs:
                continue
            seen_sigs.add(sig)

            steps = _verify_retro_step(precursors, rule, target_can, target_db)
            if not steps:
                continue
            # 仅保留真正需要关注的有机前体列表（排除无机试剂与简单溶剂）
            first_step_reacts = list(steps[0]["reactants"].keys())
            org_reqs = []
            for r in first_step_reacts:
                if r in _RETRO_TRIVIAL_CO or _retro_canon(r) in _RETRO_TRIVIAL_CO:
                    continue
                rm = Chem.MolFromSmiles(r)
                if rm is not None and any(a.GetSymbol() == "C" for a in rm.GetAtoms()):
                    org_reqs.append(_retro_canon(r) or r)
            # 若目标本身仍在反应物中则丢弃（无意义循环）
            if any(x == target_can or _to_db_key(x) == target_db for x in org_reqs):
                continue

            # 全局步签去重
            step_sig = tuple(
                (tuple(sorted(st["reactants"].items())), tuple(sorted(st["products"].items())))
                for st in steps
            )
            if step_sig in seen_sigs:
                continue
            seen_sigs.add(step_sig)

            prec_mols = [Chem.MolFromSmiles(p) for p in org_reqs]
            prec_mols = [pm for pm in prec_mols if pm is not None]
            verified.append({
                "rule_name": rule["name"],
                "category": rule["category"],
                "base_priority": rule["priority"],
                "steps": steps,
                "org_precursors": org_reqs,
                "max_prec_heavy": max((pm.GetNumHeavyAtoms() for pm in prec_mols), default=0),
                "max_prec_complexity": max((_mol_complexity(pm) for pm in prec_mols), default=0.0),
            })
            rule_hits += 1

    if len(_RETRO_EXPAND_CACHE) > 2048:
        _RETRO_EXPAND_CACHE.clear()
    _RETRO_EXPAND_CACHE[target_can] = verified
    return verified


def _retro_is_known_leaf(smi, starting_set, db_depths):
    c = _retro_canon(smi) or smi
    dk = _to_db_key(c)
    return (
        smi in starting_set or c in starting_set or dk in starting_set
        or smi in _RETRO_TRIVIAL_CO or c in _RETRO_TRIVIAL_CO
    )


def _retro_db_depth(smi, db_depths):
    c = _retro_canon(smi) or smi
    dk = _to_db_key(c)
    for k in (smi, c, dk):
        if k in db_depths:
            return db_depths[k]
    return None


def _mol_complexity(mol):
    """拓扑复杂度：综合重原子数、环数与桥头/螺环原子数，引导长线逆合成优先拆环和重排骨架。"""
    if mol is None:
        return 0.0
    try:
        ri = mol.GetRingInfo()
        n_heavy = float(mol.GetNumHeavyAtoms())
        n_rings = float(ri.NumRings())
        atom_rings = ri.AtomRings()
        bridge_spiro = 0
        if len(atom_rings) >= 2:
            for a in mol.GetAtoms():
                idx = a.GetIdx()
                cnt = sum(1 for r in atom_rings if idx in r)
                if cnt >= 2:
                    bridge_spiro += 1
        return n_heavy + n_rings * 4.5 + bridge_spiro * 3.5
    except Exception:
        return 0.0


def _retro_rank_candidate(cand, target_heavy, starting_set, db_depths, target_complexity=0.0):
    score = float(cand["base_priority"])
    precs = cand["org_precursors"]
    unknown = 0
    for p in precs:
        if _retro_is_known_leaf(p, starting_set, db_depths):
            score += 26.0
        elif _retro_db_depth(p, db_depths) is not None:
            score += 20.0 - 2.0 * min(6, _retro_db_depth(p, db_depths))
        else:
            unknown += 1
    if unknown == 0:
        score += 90.0
    cat = cand["category"]
    if cat == "ring":
        score += 18.0
    elif cat == "rearr":
        score += 16.0
    elif cat in ("cc", "eas"):
        score += 9.0
    # 抑制泛化低价值回退（芳羧酸脱羧/烯烃加氢）抢占长线展开配额
    if "芳羧酸高温脱羧" in cand.get("rule_name", ""):
        score -= 22.0
    elif "催化加氢成烷烃" in cand.get("rule_name", ""):
        score -= 14.0
    # 鼓励分子拓扑复杂度（重原子 + 环 + 桥头/螺环）明显下降
    if target_complexity > 0.0:
        max_pc = cand.get("max_prec_complexity", 0.0)
        if max_pc < target_complexity:
            score += min(24.0, (target_complexity - max_pc) * 2.2)
        elif max_pc > target_complexity + 2.0:
            score -= (max_pc - target_complexity) * 4.5
    elif cand["max_prec_heavy"] < target_heavy:
        score += min(18.0, (target_heavy - cand["max_prec_heavy"]) * 2.5)
    elif cand["max_prec_heavy"] > target_heavy:
        score -= (cand["max_prec_heavy"] - target_heavy) * 6.0
    # 避免过多步骤拉长路线
    score -= (len(cand["steps"]) - 1) * 5.0
    return score


def _select_diverse_candidates(ranked_all, limit=20):
    """类别多样性保底：避免纯 FGI 垄断前排，确保 ring/rearr/cc/eas/cn_co 均获展开配额。"""
    if len(ranked_all) <= limit:
        return ranked_all
    chosen = []
    chosen_ids = set()
    # 每类至少保底前 2 个高质量候选
    for cat in ("ring", "rearr", "cc", "eas", "cn_co"):
        cnt = 0
        for idx, c in enumerate(ranked_all):
            if c["category"] == cat and idx not in chosen_ids:
                chosen.append(c)
                chosen_ids.add(idx)
                cnt += 1
                if cnt >= 2:
                    break
    for idx, c in enumerate(ranked_all):
        if len(chosen) >= limit:
            break
        if idx not in chosen_ids:
            chosen.append(c)
            chosen_ids.add(idx)
    return chosen[:limit]


def run_retrosynthesis(target_smiles, starting_materials=None, db_solvable_depths=None,
                       max_depth=20, max_routes=5, timeout_sec=10.0):
    """L2 通用多步逆合成分析（迭代加深 + 请求级缓存 AND-OR 搜索 + L1 接轨 + 正向闭环验证，支持最高 20 步）"""
    t0 = _retro_time.monotonic()
    deadline = t0 + max(0.5, min(float(timeout_sec), 20.0))
    search_deadline = [deadline]
    max_depth = max(1, min(int(max_depth), 20))
    max_routes = max(1, min(int(max_routes), 8))

    target_can = _retro_canon(str(target_smiles or "").strip())
    if not target_can:
        return {"ok": False, "error": "invalid_smiles", "routes": [], "compounds": {}}

    target_mol_obj = Chem.MolFromSmiles(target_can)
    target_heavy = target_mol_obj.GetNumHeavyAtoms() if target_mol_obj else 16

    starting_set = _retro_build_norm_set(starting_materials or [])
    db_depths = _retro_build_norm_depth_map(db_solvable_depths or {})
    target_db = _to_db_key(target_can)

    expand_cache = {}
    fail_max_depth = {}
    best_complete_cache = {}

    def _get_expanded(node_can, n_heavy, n_comp):
        if node_can in expand_cache:
            return expand_cache[node_can]
        raw_cands = _retro_expand_single(node_can, starting_set, db_depths)
        if not raw_cands:
            expand_cache[node_can] = []
            return []
        ranked_all = sorted(
            raw_cands,
            key=lambda c: _retro_rank_candidate(c, n_heavy, starting_set, db_depths, target_complexity=n_comp),
            reverse=True,
        )
        ranked = _select_diverse_candidates(ranked_all, limit=20)
        expand_cache[node_can] = ranked
        return ranked

    def _prec_priority_key(p_smi):
        dd_p = _retro_db_depth(p_smi, db_depths)
        pm = Chem.MolFromSmiles(p_smi)
        comp = _mol_complexity(pm)
        # 优先解更接近 db_depths 或拓扑更简单的前体，快速失败剪枝
        if dd_p is not None:
            return (0, dd_p, comp)
        return (1, 0, comp)

    def _search(node_can, depth_left, ancestors, is_root=False, fgi_streak=0):
        if _retro_time.monotonic() > search_deadline[0]:
            return []
        if not is_root and _retro_is_known_leaf(node_can, starting_set, db_depths):
            return [{"steps": [], "leaves": [node_can], "db_leaves": [], "complete": True, "yield": 1.0}]
        if not is_root:
            dd = _retro_db_depth(node_can, db_depths)
            if dd is not None and dd <= depth_left:
                return [{"steps": [], "leaves": [], "db_leaves": [node_can], "complete": True, "yield": 0.90 ** max(1, dd)}]
        if depth_left <= 0:
            return []
        if not is_root:
            cached_ok = best_complete_cache.get(node_can)
            if cached_ok is not None and len(cached_ok["steps"]) <= depth_left:
                return [cached_ok]
            known_fail_d = fail_max_depth.get(node_can, -1)
            if known_fail_d >= depth_left:
                return []

        node_mol = Chem.MolFromSmiles(node_can)
        n_heavy = node_mol.GetNumHeavyAtoms() if node_mol else 10
        n_comp = _mol_complexity(node_mol)
        branch_cap = 16 if is_root else (9 if depth_left >= 6 else 6)
        ranked = _get_expanded(node_can, n_heavy, n_comp)[:branch_cap]
        if not ranked:
            if not is_root:
                fail_max_depth[node_can] = max(fail_max_depth.get(node_can, -1), depth_left)
            return []

        found = []
        cycle_skipped = False
        timed_out = False
        for cand in ranked:
            if _retro_time.monotonic() > search_deadline[0]:
                timed_out = True
                break
            precs = [p for p in cand["org_precursors"] if p not in ancestors]
            if len(precs) != len(cand["org_precursors"]):
                cycle_skipped = True
                continue
            step_count = len(cand["steps"])
            if step_count > depth_left:
                continue
            next_depth = depth_left - step_count

            need_solve = []
            direct_leaves = []
            direct_db_leaves = []
            too_large = False
            for p in precs:
                if _retro_is_known_leaf(p, starting_set, db_depths):
                    direct_leaves.append(p)
                else:
                    dd_p = _retro_db_depth(p, db_depths)
                    if dd_p is not None and dd_p <= next_depth:
                        direct_db_leaves.append(p)
                    else:
                        # 深层防膨胀护栏：阻止 15~20 步搜索陷入无意义的保护/互转膨胀
                        if not is_root and depth_left >= 6:
                            pm = Chem.MolFromSmiles(p)
                            if pm is not None and pm.GetNumHeavyAtoms() > target_heavy + 12:
                                too_large = True
                                break
                        need_solve.append(p)
            if too_large:
                continue

            # 连续纯 FGI 限深护栏：避免长线搜索在官能团间来回互变浪费深度
            is_pure_fgi = (cand["category"] == "fgi")
            next_fgi_streak = (fgi_streak + 1) if (is_pure_fgi and need_solve) else 0
            if not is_root and next_fgi_streak >= 3 and depth_left >= 4:
                continue

            # 最多支持 2 个非商业有机前体的收敛式拆解
            if len(need_solve) > 2:
                continue

            step_yield = 1.0
            for st in cand["steps"]:
                step_yield *= max(0.35, min(1.0, st["yield_ratio"]))

            if not need_solve:
                found.append({
                    "steps": list(cand["steps"]),
                    "leaves": direct_leaves,
                    "db_leaves": direct_db_leaves,
                    "complete": True,
                    "yield": step_yield,
                })
                complete_hits = sum(1 for r in found if r["complete"])
                if is_root and complete_hits >= 1:
                    search_deadline[0] = min(search_deadline[0], _retro_time.monotonic() + 0.6)
                if complete_hits >= (max_routes if is_root else 1):
                    break
                if is_root and complete_hits >= 1 and (search_deadline[0] - _retro_time.monotonic()) <= 0.0:
                    break
                continue

            if next_depth <= 0:
                if is_root and len(found) < max_routes:
                    found.append({
                        "steps": list(cand["steps"]),
                        "leaves": direct_leaves,
                        "db_leaves": direct_db_leaves + need_solve,
                        "complete": False,
                        "yield": step_yield,
                    })
                continue

            # 递归求解需要继续拆解的前体
            sub_anc = ancestors | {node_can}
            if len(need_solve) == 1:
                sub_routes = _search(need_solve[0], next_depth, sub_anc, is_root=False, fgi_streak=next_fgi_streak)
                for sr in sub_routes[:2]:
                    total_len = len(sr["steps"]) + step_count
                    if total_len > depth_left:
                        continue
                    found.append({
                        "steps": sr["steps"] + list(cand["steps"]),
                        "leaves": direct_leaves + sr["leaves"],
                        "db_leaves": direct_db_leaves + sr["db_leaves"],
                        "complete": sr["complete"],
                        "yield": sr["yield"] * step_yield,
                    })
            else:
                if next_depth < 2:
                    continue
                ordered_pair = sorted(need_solve, key=_prec_priority_key)
                p1, p2 = ordered_pair[0], ordered_pair[1]
                # 至少给第二前体保留 1 步预算
                sr1 = _search(p1, next_depth - 1, sub_anc, is_root=False, fgi_streak=next_fgi_streak)
                if not sr1:
                    continue
                pair_added = 0
                for r1 in sr1[:2]:
                    rem_after_1 = next_depth - len(r1["steps"])
                    if rem_after_1 <= 0:
                        continue
                    sr2 = _search(p2, rem_after_1, sub_anc | {p1}, is_root=False, fgi_streak=next_fgi_streak)
                    if not sr2:
                        continue
                    for r2 in sr2[:2]:
                        if len(r1["steps"]) + len(r2["steps"]) + step_count > depth_left:
                            continue
                        found.append({
                            "steps": r1["steps"] + r2["steps"] + list(cand["steps"]),
                            "leaves": direct_leaves + r1["leaves"] + r2["leaves"],
                            "db_leaves": direct_db_leaves + r1["db_leaves"] + r2["db_leaves"],
                            "complete": r1["complete"] and r2["complete"],
                            "yield": r1["yield"] * r2["yield"] * step_yield,
                        })
                        pair_added += 1
                        if pair_added >= 2:
                            break
                    if pair_added >= 2:
                        break

            if len(found) >= (max_routes * 3 if is_root else 4):
                break

        if not found and not is_root and not cycle_skipped and not timed_out and _retro_time.monotonic() <= search_deadline[0]:
            fail_max_depth[node_can] = max(fail_max_depth.get(node_can, -1), depth_left)

        # 去重并保留最优
        dedup = {}
        for r in found:
            sig = tuple(
                (tuple(sorted(st["reactants"].items())), tuple(sorted(st["products"].items())))
                for st in r["steps"]
            )
            if sig not in dedup or (r["complete"] and not dedup[sig]["complete"]):
                dedup[sig] = r

        ordered = sorted(
            dedup.values(),
            key=lambda r: (
                0 if r["complete"] else 1,
                len(r["steps"]) + len(set(r["db_leaves"])) * 0.5,
                -r["yield"],
            ),
        )
        if not is_root and ordered and ordered[0]["complete"]:
            prev_ok = best_complete_cache.get(node_can)
            if prev_ok is None or len(ordered[0]["steps"]) < len(prev_ok["steps"]):
                best_complete_cache[node_can] = ordered[0]
        return ordered[: (max_routes if is_root else 3)]

    # 迭代加深：先快速找到浅层可行解，再按需下探至 20 步；首解命中后迅速收尾避免白等超时
    depth_limits = [d for d in (2, 4, 6, 9, 13, 17, 20) if d < max_depth] + [max_depth]
    routes_raw = []
    first_complete_at = None
    for d_lim in depth_limits:
        if _retro_time.monotonic() > search_deadline[0]:
            break
        if first_complete_at is not None and (_retro_time.monotonic() - first_complete_at) > 0.6:
            break
        cur = _search(target_can, d_lim, set(), is_root=True)
        if cur:
            routes_raw = cur
            complete_cnt = sum(1 for r in cur if r["complete"])
            if complete_cnt >= 1 and first_complete_at is None:
                first_complete_at = _retro_time.monotonic()
                search_deadline[0] = min(search_deadline[0], first_complete_at + 0.6)
            if complete_cnt >= max_routes or (complete_cnt >= 1 and d_lim >= 4):
                break

    # 互变异构体回退：若主目标未找到完整解，自动尝试 5H/2H/酮-烯醇等互变异构等价体（含五元多氮环芳构化）
    if not any(r["complete"] for r in routes_raw) and _retro_time.monotonic() < deadline:
        taut_cands = _enumerate_retro_tautomers(target_can)
        for taut_smi in taut_cands:
            if _retro_time.monotonic() >= deadline:
                break
            t_dd = _retro_db_depth(taut_smi, db_depths)
            if t_dd is not None and t_dd <= max_depth:
                routes_raw = [{
                    "steps": [],
                    "leaves": [],
                    "db_leaves": [taut_smi],
                    "complete": True,
                    "yield": 0.92 ** max(1, t_dd),
                }]
                break
            for d_lim in [d for d in (4, 8, 12, 20) if d < max_depth] + [max_depth]:
                if _retro_time.monotonic() >= deadline:
                    break
                t_cur = _search(taut_smi, d_lim, set(), is_root=True)
                if t_cur and any(r["complete"] for r in t_cur):
                    routes_raw = t_cur
                    break
            if any(r["complete"] for r in routes_raw):
                break
    # 收集所有路线涉及的化合物元信息（含 2D 键线式）
    involved_smis = {target_db}
    out_routes = []
    for r in routes_raw:
        # 去重重复步骤（收敛路线可能共享同一前体）
        seen_st = set()
        clean_steps = []
        for st in r["steps"]:
            st_sig = (tuple(sorted(st["reactants"].items())), tuple(sorted(st["products"].items())))
            if st_sig in seen_st:
                continue
            seen_st.add(st_sig)
            clean_steps.append(st)
        if len(clean_steps) > max_depth:
            continue
        for st in clean_steps:
            involved_smis.update(st["reactants"].keys())
            involved_smis.update(st["products"].keys())
            if st.get("catalyst"):
                for part in st["catalyst"].split(","):
                    p = part.strip()
                    if p and ":" not in p and " " not in p and Chem.MolFromSmiles(p):
                        involved_smis.add(p)
        leaves_db = sorted({_to_db_key(s) for s in r["leaves"]})
        db_leaves_db = sorted({_to_db_key(s) for s in r["db_leaves"]})
        out_routes.append({
            "steps": clean_steps,
            "starting_materials": leaves_db,
            "db_bridge_nodes": db_leaves_db,
            "complete": bool(r["complete"]),
            "estimated_yield": round(float(r["yield"]), 4),
            "source_mode": "hybrid_rdkit" if db_leaves_db else "rdkit_l2",
        })

    compounds = {}
    for sm in involved_smis:
        ci = compute_compound_info(sm)
        if ci is not None:
            ci = dict(ci)
            ci["smiles"] = sm
            compounds[sm] = ci

    return {
        "ok": True,
        "target_smiles": target_db,
        "elapsed_ms": int((_retro_time.monotonic() - t0) * 1000),
        "retro_rules": len(COMPILED_RETRO_RULES),
        "routes": out_routes,
        "compounds": compounds,
    }


def build_prediction_response(tpl, react_map, prod_map):
    mapped_prod = {}
    for sm, v in prod_map.items():
        k = _to_db_key(sm)
        mapped_prod[k] = mapped_prod.get(k, 0.0) + v
    compounds = []
    seen = set()
    for sm in mapped_prod.keys():
        if sm in seen:
            continue
        seen.add(sm)
        ci = compute_compound_info(sm)
        if ci is not None:
            ci = dict(ci)
            ci["smiles"] = sm
            compounds.append(ci)
    return {
        "matched": True,
        "reaction": {
            "name": tpl["name"],
            "reactants": react_map,
            "products": mapped_prod,
            "catalyst": tpl["catalyst"],
            "water_sensitive": tpl["water_sensitive"],
            "min_temp_k": tpl["min_temp_k"],
            "max_temp_k": tpl["max_temp_k"],
            "base_rate": tpl["base_rate"],
            "yield_ratio": tpl["yield_ratio"],
            "enthalpy_kj": tpl["enthalpy_kj"],
            "releases_gas": tpl["releases_gas"],
        },
        "compounds": compounds,
    }


class ChemLabHandler(BaseHTTPRequestHandler):
    def log_message(self, format, *args):
        return

    def _send_json(self, code, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > 2 * 1024 * 1024:
            return {}
        raw = self.rfile.read(length)
        return json.loads(raw.decode("utf-8"))

    def do_GET(self):
        if self.path == "/health":
            self._send_json(200, {
                "ok": True,
                "rdkit": rdkit.__version__,
                "templates": len(TEMPLATES),
                "retro_rules": len(COMPILED_RETRO_RULES),
            })
        else:
            self._send_json(404, {"ok": False, "error": "not_found"})

    def do_POST(self):
        try:
            data = self._read_json()
            if self.path == "/compound":
                sm = str(data.get("smiles", "")).strip()
                name_zh = data.get("name_zh")
                ci = compute_compound_info(sm, name_zh=name_zh)
                if ci is None:
                    self._send_json(200, {"ok": False, "error": "invalid_smiles"})
                else:
                    self._send_json(200, {"ok": True, "compound": ci})
                return

            if self.path == "/predict":
                reactants = list(data.get("reactants", []))
                catalysts = list(data.get("catalysts", []))
                temp_k = float(data.get("temp_k", 350.0))
                has_water = bool(data.get("has_water", False))
                max_results = int(data.get("max_results", 4))
                res = predict_reaction(reactants, catalysts, temp_k, has_water, max_results=max_results)
                self._send_json(200, res)
                return

            if self.path == "/diagnose":
                reactants = list(data.get("reactants", []))
                catalysts = list(data.get("catalysts", []))
                temp_k = float(data.get("temp_k", 350.0))
                has_water = bool(data.get("has_water", False))
                res = diagnose_near_misses(reactants, catalysts, temp_k, has_water)
                self._send_json(200, res)
                return

            if self.path == "/retrosynthesis":
                target_smiles = str(data.get("target_smiles", "")).strip()
                starting_materials = list(data.get("starting_materials", []))
                db_depths = data.get("db_solvable_depths", {})
                max_depth = int(data.get("max_depth", 20))
                max_routes = int(data.get("max_routes", 5))
                timeout_sec = float(data.get("timeout_sec", 10.0))
                res = run_retrosynthesis(
                    target_smiles,
                    starting_materials=starting_materials,
                    db_solvable_depths=db_depths,
                    max_depth=max_depth,
                    max_routes=max_routes,
                    timeout_sec=timeout_sec,
                )
                self._send_json(200, res)
                return

            self._send_json(404, {"ok": False, "error": "not_found"})
        except Exception as e:
            self._send_json(500, {"ok": False, "error": str(e)})


def main():
    parser = argparse.ArgumentParser(description="ChemLab RDKit SMARTS Live Prediction Server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=18473)
    args = parser.parse_args()

    server = ThreadingHTTPServer((args.host, args.port), ChemLabHandler)
    print(f"[ChemLab-RDKit] Listening on http://{args.host}:{args.port} | RDKit {rdkit.__version__} | {len(TEMPLATES)} SMARTS templates", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
