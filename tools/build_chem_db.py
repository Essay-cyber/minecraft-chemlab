#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ChemLab (Minecraft 1.20.1 Forge) 离线 SQLite 反应库构建工具
输出文件：reactions.db（放入游戏目录 config/chemlab/reactions.db 即可生效）

用法示例：
  1. 离线快速构建基础硬核有机库：
     python tools/build_chem_db.py -o run/config/chemlab/reactions.db
  2. 联网调用 PubChem 补全/校验缺失物性：
     python tools/build_chem_db.py -o run/config/chemlab/reactions.db --fetch-pubchem
  3. 批量追加外部 JSON 反应包或 ORD/USPTO 清洗后的 CSV：
     python tools/build_chem_db.py -o run/config/chemlab/reactions.db --extra-json my_reactions.json --import-csv ord_filtered.csv
"""

import argparse
import csv
import json
import re
import sqlite3
import time
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import requests
from rdkit import Chem
from rdkit.Chem import AllChem, Crippen, Descriptors, rdMolDescriptors

try:
    from organic_library_data import EXTRA_COMPOUNDS, EXTRA_REACTIONS
except ImportError:
    EXTRA_COMPOUNDS, EXTRA_REACTIONS = [], []


def canonicalize_smiles(raw_smiles: str) -> str:
    mol = Chem.MolFromSmiles(raw_smiles)
    if mol is None:
        raise ValueError(f"无效 SMILES: {raw_smiles}")
    return Chem.MolToSmiles(mol, canonical=True, isomericSmiles=True)


def _load_server_build_graph_2d():
    try:
        import importlib.util
        server_path = Path(__file__).resolve().parent.parent / "src" / "main" / "resources" / "data" / "chemlab" / "chemlab_rdkit_server.py"
        if server_path.exists():
            spec = importlib.util.spec_from_file_location("chemlab_rdkit_server_g2d", str(server_path))
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            return getattr(mod, "build_graph_2d", None)
    except Exception:
        pass
    return None


_SERVER_BUILD_GRAPH_2D = _load_server_build_graph_2d()


def compute_graph_2d(mol: Chem.Mol) -> str:
    """
    计算归一化到 [0.0, 1.0] 的紧凑 2D 键线式 JSON（立体笼状/桥环自动启用 3D 最优投影与 z 深度）：
    {"a":[["C",0.12,0.50,0,3],["O",0.88,0.50,0,1]],"b":[[0,1,1]],"z":[...]}
    b[2]: 1=单键, 2=双键, 3=三键, 4=芳香键
    """
    if _SERVER_BUILD_GRAPH_2D is not None:
        try:
            g = _SERVER_BUILD_GRAPH_2D(mol)
            if g:
                return g
        except Exception:
            pass
    m = Chem.Mol(mol)
    AllChem.Compute2DCoords(m)
    conf = m.GetConformer()

    coords = [(conf.GetAtomPosition(i).x, conf.GetAtomPosition(i).y) for i in range(m.GetNumAtoms())]
    if not coords:
        return json.dumps({"a": [], "b": []}, separators=(",", ":"))

    xs = [p[0] for p in coords]
    ys = [p[1] for p in coords]
    min_x, max_x = min(xs), max(xs)
    min_y, max_y = min(ys), max(ys)
    span = max(max_x - min_x, max_y - min_y, 1e-3)

    pad = 0.1
    scale = (1.0 - 2 * pad) / span
    cx = (min_x + max_x) / 2.0
    cy = (min_y + max_y) / 2.0

    atoms = []
    for i, atom in enumerate(m.GetAtoms()):
        nx = round(0.5 + (coords[i][0] - cx) * scale, 3)
        # Y 轴翻转以适配 Minecraft GUI 左上角为原点的坐标系
        ny = round(0.5 - (coords[i][1] - cy) * scale, 3)
        atoms.append([atom.GetSymbol(), nx, ny, atom.GetFormalCharge(), atom.GetTotalNumHs()])

    bond_map = {
        Chem.BondType.SINGLE: 1,
        Chem.BondType.DOUBLE: 2,
        Chem.BondType.TRIPLE: 3,
        Chem.BondType.AROMATIC: 4,
    }
    bonds = []
    for bond in m.GetBonds():
        btype = bond_map.get(bond.GetBondType(), 1)
        bonds.append([bond.GetBeginAtomIdx(), bond.GetEndAtomIdx(), btype])

    return json.dumps({"a": atoms, "b": bonds}, separators=(",", ":"))


def estimate_missing_properties(mol: Chem.Mol) -> Dict[str, float]:
    """当未知分子未命中字典且未联网时，用分子描述符做物理合理估算"""
    mw = Descriptors.MolWt(mol)
    tpsa = Descriptors.TPSA(mol)
    logp = Crippen.MolLogP(mol)
    hbd = rdMolDescriptors.CalcNumHBD(mol)

    est_bp_k = min(900.0, max(180.0, 220.0 + 1.65 * mw + 1.1 * tpsa + 18.0 * hbd))
    est_mp_k = min(est_bp_k - 25.0, max(120.0, est_bp_k * 0.62))
    est_density = min(1.8, max(0.65, 0.78 + 0.0018 * mw + 0.002 * tpsa))
    return {
        "molar_mass": round(mw, 3),
        "bp_k": round(est_bp_k, 2),
        "mp_k": round(est_mp_k, 2),
        "density": round(est_density, 3),
        "logp": round(logp, 3),
    }


def fetch_pubchem_props(smiles: str, timeout: float = 6.0) -> Dict[str, object]:
    """可选联网：调用 PubChem PUG REST + PUG-View 提取精确分子式、名称与实验沸点"""
    out: Dict[str, object] = {}
    try:
        url = (
            "https://pubchem.ncbi.nlm.nih.gov/rest/pug/compound/smiles/"
            f"{requests.utils.quote(smiles, safe='')}/property/"
            "MolecularFormula,MolecularWeight,XLogP,Title/JSON"
        )
        r = requests.get(url, timeout=timeout)
        if r.status_code == 200:
            props = r.json()["PropertyTable"]["Properties"][0]
            if "MolecularFormula" in props:
                out["formula"] = props["MolecularFormula"]
            if "MolecularWeight" in props:
                out["molar_mass"] = float(props["MolecularWeight"])
            if "XLogP" in props:
                out["logp"] = float(props["XLogP"])
            if "Title" in props:
                out["name_en"] = props["Title"]
            cid = props.get("CID")

            if cid:
                pv_url = f"https://pubchem.ncbi.nlm.nih.gov/rest/pug_view/data/compound/{cid}/JSON?heading=Boiling+Point"
                pv = requests.get(pv_url, timeout=timeout)
                if pv.status_code == 200:
                    text = json.dumps(pv.json())
                    m = re.search(r"(-?\d+(?:\.\d+)?)\s*(?:°|deg)?\s*C", text)
                    if m:
                        out["bp_k"] = round(float(m.group(1)) + 273.15, 2)
    except Exception:
        pass
    return out


# 内置精选硬核有机化学数据集（溶剂 + 原料 + 无机辅助试剂 + 合成产物）
# 格式：(smiles, 中文名, bp_k, mp_k, density, pka_or_None, color_rgb)
BUILTIN_COMPOUNDS: List[Tuple[str, str, float, float, float, Optional[float], int]] = [
    # 常见溶剂
    ("O", "水", 373.15, 273.15, 1.000, 15.7, 0xA8D8FF),
    ("CO", "甲醇", 337.85, 175.55, 0.792, 15.5, 0xE6F3FF),
    ("CCO", "乙醇", 351.45, 159.05, 0.789, 16.0, 0xE8F4FF),
    ("CC(C)CCO", "异戊醇", 404.25, 155.95, 0.810, 16.1, 0xEFF6FF),
    ("CC(=O)C", "丙酮", 329.25, 178.45, 0.784, 19.2, 0xF2F7FF),
    ("CCOCC", "乙醚", 307.75, 156.85, 0.713, None, 0xF5FAFF),
    ("C1CCOC1", "四氢呋喃 (THF)", 339.15, 164.75, 0.888, None, 0xF0F7FF),
    ("ClCCl", "二氯甲烷 (DCM)", 312.75, 176.45, 1.326, None, 0xE2F0F5),
    ("ClC(Cl)Cl", "氯仿", 334.35, 209.65, 1.489, None, 0xDFEEF4),
    ("CCOC(C)=O", "乙酸乙酯", 350.25, 189.55, 0.902, None, 0xFFFBE0),
    ("CCCCCC", "正己烷", 341.85, 177.85, 0.655, None, 0xF7FAFC),
    ("Cc1ccccc1", "甲苯", 383.75, 178.15, 0.867, None, 0xF4F6FA),
    ("c1ccccc1", "苯", 353.25, 278.65, 0.876, None, 0xF5F7FF),
    ("CN(C)C=O", "N,N-二甲基甲酰胺 (DMF)", 426.15, 212.15, 0.944, None, 0xF5F2E6),
    ("CS(=O)C", "二甲基亚砜 (DMSO)", 462.15, 291.65, 1.100, 35.0, 0xF4F4EE),

    # 羧酸 / 酸酐 / 酰氯 / 醛 / 酮 / 醇
    ("CC(=O)O", "乙酸", 391.05, 289.75, 1.049, 4.76, 0xF0F5FA),
    ("CC(=O)OC(C)=O", "乙酸酐", 412.95, 200.05, 1.082, None, 0xECEFF5),
    ("CC(=O)Cl", "乙酰氯", 324.15, 161.15, 1.104, None, 0xE8ECEF),
    ("CC=O", "乙醛", 293.35, 150.15, 0.784, None, 0xF3F9FF),
    ("O=C(O)c1ccccc1", "苯甲酸", 522.35, 395.55, 1.266, 4.20, 0xFAFAFA),
    ("O=C([O-])c1ccccc1.[Na+]", "苯甲酸钠", 750.00, 683.15, 1.440, None, 0xFCFCFE),
    ("O=C(Cl)c1ccccc1", "苯甲酰氯", 470.35, 272.15, 1.211, None, 0xEEF2F0),
    ("O=Cc1ccccc1", "苯甲醛", 451.25, 247.15, 1.044, None, 0xFFF7D6),
    ("OCc1ccccc1", "苯甲醇", 478.45, 257.85, 1.044, 15.4, 0xF2F6FA),
    ("CC(=O)c1ccccc1", "苯乙酮", 475.15, 293.15, 1.028, 18.3, 0xFFF9E6),
    ("CC(O)c1ccccc1", "1-苯乙醇", 477.15, 293.15, 1.012, 15.5, 0xF5F8FC),
    ("OC(c1ccccc1)c1ccccc1", "二苯甲醇", 571.15, 342.15, 1.160, None, 0xFCFCFC),

    # 芳环衍生物、医药/香料中间体与目标产物
    ("Oc1ccccc1", "苯酚", 454.95, 313.65, 1.070, 9.95, 0xFFEBF0),
    ("O=C(O)c1ccccc1O", "水杨酸", 484.15, 431.75, 1.443, 2.97, 0xFFFFFF),
    ("CC(=O)Oc1ccccc1C(=O)O", "阿司匹林 (乙酰水杨酸)", 413.15, 408.15, 1.400, 3.50, 0xFFFFFF),
    ("COC(=O)c1ccccc1O", "水杨酸甲酯 (冬青油)", 495.15, 264.55, 1.174, 9.80, 0xFFF5D1),
    ("CC(=O)OCCC(C)C", "乙酸异戊酯 (香蕉油)", 415.15, 194.65, 0.876, None, 0xFFF8CC),
    ("CCOC(=O)c1ccccc1", "苯甲酸乙酯", 485.75, 238.55, 1.047, None, 0xFFFDF0),
    ("O=[N+]([O-])c1ccccc1", "硝基苯", 484.05, 278.85, 1.200, None, 0xF2DC79),
    ("Nc1ccccc1", "苯胺", 457.25, 267.15, 1.022, 4.60, 0xE6C999),
    ("CC(=O)Nc1ccccc1", "乙酰苯胺", 577.15, 387.45, 1.219, None, 0xF8F8F5),
    ("O=C(Nc1ccccc1)c1ccccc1", "N-苯基苯甲酰胺", 600.00, 436.15, 1.315, None, 0xF9F9F9),
    ("Nc1ccc(O)cc1", "对氨基苯酚", 557.15, 460.15, 1.290, 5.48, 0xE8D8C8),
    ("CC(=O)Nc1ccc(O)cc1", "对乙酰氨基酚 (扑热息痛)", 660.00, 442.15, 1.263, 9.38, 0xFFFFFF),

    # 卤代烃、烯烃、二烯体与格氏试剂
    ("Brc1ccccc1", "溴苯", 429.15, 242.45, 1.495, None, 0xF5EFE0),
    ("Clc1ccccc1", "氯苯", 404.85, 227.95, 1.106, None, 0xF0F5F2),
    ("CCBr", "溴乙烷", 311.55, 154.55, 1.460, None, 0xEFECE0),
    ("C=C", "乙烯", 169.45, 103.95, 0.568, None, 0xEAF5FF),
    ("C=CC=C", "1,3-丁二烯", 268.75, 164.25, 0.615, None, 0xEDF4FF),
    ("O=C1OC(=O)C=C1", "顺丁烯二酸酐", 475.15, 326.05, 1.480, None, 0xFAFAFA),
    ("O=C1OC(=O)C2CC=CCC12", "四氢苯酐", 520.00, 373.15, 1.380, None, 0xF7F7F7),
    ("c1ccccc1[Mg]Br", "苯基溴化镁 (格氏试剂)", 400.00, 310.00, 1.120, None, 0xB89B72),
    ("CC[Mg]Br", "乙基溴化镁 (格氏试剂)", 380.00, 300.00, 1.050, None, 0xC4AA82),

    # 无机/有机强酸催化试剂与小分子副产物
    ("O=[N+]([O-])O", "浓硝酸", 356.15, 231.15, 1.510, -1.4, 0xFFF2B2),
    ("O=S(=O)(O)O", "浓硫酸", 610.15, 283.15, 1.830, -3.0, 0xF0F0E8),
    ("Cl", "氯化氢 / 浓盐酸", 188.15, 158.95, 1.180, -6.3, 0xE8F8F0),
    ("Br", "溴化氢 / 氢溴酸", 206.75, 186.25, 1.490, -8.7, 0xF5E6D3),
    ("O=Cl(=O)(=O)O", "高氯酸 (HClO4)", 476.15, 255.15, 1.670, -10.0, 0xEFF7FA),
    ("O=S(=O)(O)C(F)(F)F", "三氟甲磺酸 (TfOH)", 435.15, 233.15, 1.696, -14.7, 0xECF4F8),
    ("Cc1ccc(S(=O)(=O)O)cc1", "对甲苯磺酸 (TsOH)", 565.15, 377.15, 1.240, -2.8, 0xFAFAFC),
    ("O=P(O)(O)O", "浓磷酸 (H3PO4)", 486.15, 315.50, 1.685, 2.15, 0xF4F7F2),
    ("BrBr", "液溴", 331.95, 265.95, 3.102, None, 0x8B2500),
    ("O=S(Cl)Cl", "氯化亚砜 (SOCl2)", 347.75, 168.65, 1.638, None, 0xEDF2D8),
    ("O=S=O", "二氧化硫", 263.15, 197.65, 1.434, None, 0xE6E6C8),
    ("[H][H]", "氢气", 20.28, 13.99, 0.071, None, 0xFFFFFF),
    ("O=C=O", "二氧化碳", 194.65, 216.55, 1.101, None, 0xF0F0F0),
    ("[Mg]", "镁屑", 1363.15, 923.15, 1.738, None, 0xD0D4D8),
    ("[Na+].[OH-]", "氢氧化钠", 1661.15, 596.15, 2.130, None, 0xFFFFFF),
    ("[Na+].[Br-]", "溴化钠", 1663.15, 1020.15, 3.210, None, 0xFFFFFF),
    ("[Na+].[Cl-]", "氯化钠", 1738.15, 1074.15, 2.165, None, 0xFFFFFF),
    ("[Na+].[BH4-]", "硼氢化钠 (NaBH4)", 773.15, 673.15, 1.074, None, 0xFFFFFF),
]

# 内置经典硬核有机合成路线（支持多步串联）
BUILTIN_REACTIONS = [
    {
        "name": "费歇尔酯化：合成乙酸乙酯",
        "reactants": {"CCO": 1.0, "CC(=O)O": 1.0},
        "products": {"CCOC(C)=O": 1.0, "O": 1.0},
        "catalyst": "acid:fischer_esterification",
        "water_sensitive": False,
        "min_temp_k": 333.15,
        "max_temp_k": 393.15,
        "base_rate": 0.04,
        "yield_ratio": 0.78,
        "enthalpy_kj": -10.0,
        "releases_gas": False,
    },
    {
        "name": "费歇尔酯化：合成乙酸异戊酯 (香蕉油)",
        "reactants": {"CC(C)CCO": 1.0, "CC(=O)O": 1.0},
        "products": {"CC(=O)OCCC(C)C": 1.0, "O": 1.0},
        "catalyst": "acid:fischer_esterification",
        "water_sensitive": False,
        "min_temp_k": 353.15,
        "max_temp_k": 413.15,
        "base_rate": 0.035,
        "yield_ratio": 0.80,
        "enthalpy_kj": -11.0,
        "releases_gas": False,
    },
    {
        "name": "费歇尔酯化：合成水杨酸甲酯 (冬青油)",
        "reactants": {"O=C(O)c1ccccc1O": 1.0, "CO": 1.0},
        "products": {"COC(=O)c1ccccc1O": 1.0, "O": 1.0},
        "catalyst": "acid:fischer_esterification",
        "water_sensitive": False,
        "min_temp_k": 333.15,
        "max_temp_k": 363.15,
        "base_rate": 0.03,
        "yield_ratio": 0.75,
        "enthalpy_kj": -9.0,
        "releases_gas": False,
    },
    {
        "name": "费歇尔酯化：合成苯甲酸乙酯",
        "reactants": {"O=C(O)c1ccccc1": 1.0, "CCO": 1.0},
        "products": {"CCOC(=O)c1ccccc1": 1.0, "O": 1.0},
        "catalyst": "acid:fischer_esterification",
        "water_sensitive": False,
        "min_temp_k": 343.15,
        "max_temp_k": 383.15,
        "base_rate": 0.035,
        "yield_ratio": 0.82,
        "enthalpy_kj": -10.0,
        "releases_gas": False,
    },
    {
        "name": "Kolbe-Schmitt 羧化：苯酚制水杨酸",
        "reactants": {"Oc1ccccc1": 1.0, "O=C=O": 1.0},
        "products": {"O=C(O)c1ccccc1O": 1.0},
        "catalyst": "NaOH",
        "water_sensitive": True,
        "min_temp_k": 398.15,
        "max_temp_k": 443.15,
        "base_rate": 0.025,
        "yield_ratio": 0.82,
        "enthalpy_kj": -28.0,
        "releases_gas": False,
    },
    {
        "name": "乙酰化：水杨酸合成阿司匹林",
        "reactants": {"O=C(O)c1ccccc1O": 1.0, "CC(=O)OC(C)=O": 1.0},
        "products": {"CC(=O)Oc1ccccc1C(=O)O": 1.0, "CC(=O)O": 1.0},
        "catalyst": "acid:acylation",
        "water_sensitive": True,
        "min_temp_k": 323.15,
        "max_temp_k": 363.15,
        "base_rate": 0.05,
        "yield_ratio": 0.88,
        "enthalpy_kj": -42.0,
        "releases_gas": False,
    },
    {
        "name": "乙酰化：对氨基苯酚合成扑热息痛",
        "reactants": {"Nc1ccc(O)cc1": 1.0, "CC(=O)OC(C)=O": 1.0},
        "products": {"CC(=O)Nc1ccc(O)cc1": 1.0, "CC(=O)O": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 313.15,
        "max_temp_k": 353.15,
        "base_rate": 0.055,
        "yield_ratio": 0.90,
        "enthalpy_kj": -55.0,
        "releases_gas": False,
    },
    {
        "name": "芳环亲电硝化：苯制硝基苯",
        "reactants": {"c1ccccc1": 1.0, "O=[N+]([O-])O": 1.0},
        "products": {"O=[N+]([O-])c1ccccc1": 1.0, "O": 1.0},
        "catalyst": "acid:nitration",
        "water_sensitive": False,
        "min_temp_k": 323.15,
        "max_temp_k": 343.15,
        "base_rate": 0.05,
        "yield_ratio": 0.90,
        "enthalpy_kj": -117.0,
        "releases_gas": False,
    },
    {
        "name": "催化加氢还原：硝基苯制苯胺",
        "reactants": {"O=[N+]([O-])c1ccccc1": 1.0, "[H][H]": 3.0},
        "products": {"Nc1ccccc1": 1.0, "O": 2.0},
        "catalyst": "Pd/C",
        "water_sensitive": False,
        "min_temp_k": 303.15,
        "max_temp_k": 373.15,
        "base_rate": 0.045,
        "yield_ratio": 0.94,
        "enthalpy_kj": -493.0,
        "releases_gas": False,
    },
    {
        "name": "乙酰化：苯胺制乙酰苯胺",
        "reactants": {"Nc1ccccc1": 1.0, "CC(=O)OC(C)=O": 1.0},
        "products": {"CC(=O)Nc1ccccc1": 1.0, "CC(=O)O": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 298.15,
        "max_temp_k": 363.15,
        "base_rate": 0.06,
        "yield_ratio": 0.92,
        "enthalpy_kj": -62.0,
        "releases_gas": False,
    },
    {
        "name": "酰氯化：乙酸制乙酰氯 (SOCl2)",
        "reactants": {"CC(=O)O": 1.0, "O=S(Cl)Cl": 1.0},
        "products": {"CC(=O)Cl": 1.0, "O=S=O": 1.0, "Cl": 1.0},
        "catalyst": None,
        "water_sensitive": True,
        "min_temp_k": 318.15,
        "max_temp_k": 353.15,
        "base_rate": 0.05,
        "yield_ratio": 0.90,
        "enthalpy_kj": -35.0,
        "releases_gas": True,
    },
    {
        "name": "酰氯化：苯甲酸制苯甲酰氯 (SOCl2)",
        "reactants": {"O=C(O)c1ccccc1": 1.0, "O=S(Cl)Cl": 1.0},
        "products": {"O=C(Cl)c1ccccc1": 1.0, "O=S=O": 1.0, "Cl": 1.0},
        "catalyst": None,
        "water_sensitive": True,
        "min_temp_k": 343.15,
        "max_temp_k": 363.15,
        "base_rate": 0.04,
        "yield_ratio": 0.91,
        "enthalpy_kj": -32.0,
        "releases_gas": True,
    },
    {
        "name": "Schotten-Baumann 酰胺化：制 N-苯基苯甲酰胺",
        "reactants": {"O=C(Cl)c1ccccc1": 1.0, "Nc1ccccc1": 1.0},
        "products": {"O=C(Nc1ccccc1)c1ccccc1": 1.0, "Cl": 1.0},
        "catalyst": None,
        "water_sensitive": True,
        "min_temp_k": 273.15,
        "max_temp_k": 318.15,
        "base_rate": 0.08,
        "yield_ratio": 0.93,
        "enthalpy_kj": -85.0,
        "releases_gas": True,
    },
    {
        "name": "Friedel-Crafts 酰基化：苯制苯乙酮",
        "reactants": {"c1ccccc1": 1.0, "CC(=O)Cl": 1.0},
        "products": {"CC(=O)c1ccccc1": 1.0, "Cl": 1.0},
        "catalyst": "AlCl3",
        "water_sensitive": True,
        "min_temp_k": 278.15,
        "max_temp_k": 333.15,
        "base_rate": 0.05,
        "yield_ratio": 0.85,
        "enthalpy_kj": -72.0,
        "releases_gas": True,
    },
    {
        "name": "羰基还原：苯乙酮制 1-苯乙醇 (NaBH4)",
        "reactants": {"CC(=O)c1ccccc1": 1.0, "[Na+].[BH4-]": 0.25, "O": 1.0},
        "products": {"CC(O)c1ccccc1": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 273.15,
        "max_temp_k": 318.15,
        "base_rate": 0.06,
        "yield_ratio": 0.94,
        "enthalpy_kj": -65.0,
        "releases_gas": False,
    },
    {
        "name": "羰基还原：苯甲醛制苯甲醇 (NaBH4)",
        "reactants": {"O=Cc1ccccc1": 1.0, "[Na+].[BH4-]": 0.25, "O": 1.0},
        "products": {"OCc1ccccc1": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 273.15,
        "max_temp_k": 313.15,
        "base_rate": 0.07,
        "yield_ratio": 0.95,
        "enthalpy_kj": -68.0,
        "releases_gas": False,
    },
    {
        "name": "亲电溴代：苯制溴苯",
        "reactants": {"c1ccccc1": 1.0, "BrBr": 1.0},
        "products": {"Brc1ccccc1": 1.0, "Br": 1.0},
        "catalyst": "FeBr3",
        "water_sensitive": True,
        "min_temp_k": 298.15,
        "max_temp_k": 333.15,
        "base_rate": 0.045,
        "yield_ratio": 0.86,
        "enthalpy_kj": -54.0,
        "releases_gas": True,
    },
    {
        "name": "亲核取代：乙醇制溴乙烷",
        "reactants": {"CCO": 1.0, "Br": 1.0},
        "products": {"CCBr": 1.0, "O": 1.0},
        "catalyst": "acid:substitution",
        "water_sensitive": False,
        "min_temp_k": 333.15,
        "max_temp_k": 373.15,
        "base_rate": 0.04,
        "yield_ratio": 0.84,
        "enthalpy_kj": -18.0,
        "releases_gas": False,
    },
    {
        "name": "格氏试剂制备：溴苯制苯基溴化镁 (需绝对无水)",
        "reactants": {"Brc1ccccc1": 1.0, "[Mg]": 1.0},
        "products": {"c1ccccc1[Mg]Br": 1.0},
        "catalyst": "C1CCOC1",
        "water_sensitive": True,
        "min_temp_k": 308.15,
        "max_temp_k": 343.15,
        "base_rate": 0.035,
        "yield_ratio": 0.90,
        "enthalpy_kj": -165.0,
        "releases_gas": False,
    },
    {
        "name": "格氏加成：苯基溴化镁 + 苯甲醛制二苯甲醇",
        "reactants": {"c1ccccc1[Mg]Br": 1.0, "O=Cc1ccccc1": 1.0},
        "products": {"OC(c1ccccc1)c1ccccc1": 1.0},
        "catalyst": None,
        "water_sensitive": True,
        "min_temp_k": 273.15,
        "max_temp_k": 308.15,
        "base_rate": 0.07,
        "yield_ratio": 0.88,
        "enthalpy_kj": -140.0,
        "releases_gas": False,
    },
    {
        "name": "格氏试剂遇水剧烈淬灭（危险副反应）",
        "reactants": {"c1ccccc1[Mg]Br": 1.0, "O": 1.0},
        "products": {"c1ccccc1": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 273.15,
        "max_temp_k": 500.0,
        "base_rate": 0.50,
        "yield_ratio": 0.99,
        "enthalpy_kj": -220.0,
        "releases_gas": False,
    },
    {
        "name": "酸催化分子内脱水：乙醇制乙烯",
        "reactants": {"CCO": 1.0},
        "products": {"C=C": 1.0, "O": 1.0},
        "catalyst": "acid:dehydration",
        "water_sensitive": False,
        "min_temp_k": 438.15,
        "max_temp_k": 463.15,
        "base_rate": 0.04,
        "yield_ratio": 0.85,
        "enthalpy_kj": 45.0,
        "releases_gas": True,
    },
    {
        "name": "Diels-Alder [4+2] 环加成：制四氢苯酐",
        "reactants": {"C=CC=C": 1.0, "O=C1OC(=O)C=C1": 1.0},
        "products": {"O=C1OC(=O)C2CC=CCC12": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 298.15,
        "max_temp_k": 373.15,
        "base_rate": 0.06,
        "yield_ratio": 0.96,
        "enthalpy_kj": -160.0,
        "releases_gas": False,
    },
    {
        "name": "康尼查罗歧化反应 (Cannizzaro)：苯甲醛制苯甲醇与苯甲酸钠",
        "reactants": {"O=Cc1ccccc1": 2.0, "[Na+].[OH-]": 1.0},
        "products": {"OCc1ccccc1": 1.0, "O=C([O-])c1ccccc1.[Na+]": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 293.15,
        "max_temp_k": 403.15,
        "base_rate": 0.055,
        "yield_ratio": 0.92,
        "enthalpy_kj": -48.0,
        "releases_gas": False,
    },
    {
        "name": "酸化析晶：苯甲酸钠 + 盐酸制苯甲酸",
        "reactants": {"O=C([O-])c1ccccc1.[Na+]": 1.0, "Cl": 1.0},
        "products": {"O=C(O)c1ccccc1": 1.0, "[Na+].[Cl-]": 1.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 273.15,
        "max_temp_k": 363.15,
        "base_rate": 0.12,
        "yield_ratio": 0.96,
        "enthalpy_kj": -22.0,
        "releases_gas": False,
    },
    {
        "name": "酸化析晶：苯甲酸钠 + 硫酸制苯甲酸",
        "reactants": {"O=C([O-])c1ccccc1.[Na+]": 2.0, "O=S(=O)(O)O": 1.0},
        "products": {"O=C(O)c1ccccc1": 2.0},
        "catalyst": None,
        "water_sensitive": False,
        "min_temp_k": 273.15,
        "max_temp_k": 363.15,
        "base_rate": 0.12,
        "yield_ratio": 0.96,
        "enthalpy_kj": -25.0,
        "releases_gas": False,
    },
]

SCHEMA_SQL = """
PRAGMA journal_mode = WAL;
PRAGMA synchronous = NORMAL;

CREATE TABLE IF NOT EXISTS compounds (
    smiles TEXT PRIMARY KEY,
    name_zh TEXT NOT NULL,
    formula TEXT NOT NULL,
    molar_mass REAL NOT NULL,
    bp_k REAL NOT NULL,
    mp_k REAL NOT NULL,
    density REAL NOT NULL,
    logp REAL NOT NULL,
    pka REAL,
    color_rgb INTEGER NOT NULL,
    graph_2d TEXT
);

CREATE TABLE IF NOT EXISTS reactions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    reactant_count INTEGER NOT NULL,
    reactants_json TEXT NOT NULL,
    products_json TEXT NOT NULL,
    catalyst TEXT,
    water_sensitive INTEGER NOT NULL DEFAULT 0,
    min_temp_k REAL NOT NULL,
    max_temp_k REAL NOT NULL,
    base_rate REAL NOT NULL DEFAULT 0.05,
    yield_ratio REAL NOT NULL DEFAULT 0.85,
    enthalpy_kj REAL NOT NULL DEFAULT -20.0,
    releases_gas INTEGER NOT NULL DEFAULT 0,
    source TEXT NOT NULL DEFAULT 'builtin'
);

CREATE TABLE IF NOT EXISTS reaction_reactants (
    reactant_smiles TEXT NOT NULL,
    reaction_id INTEGER NOT NULL,
    PRIMARY KEY (reactant_smiles, reaction_id)
) WITHOUT ROWID;
"""


def upsert_compound_from_smiles(
    cur: sqlite3.Cursor,
    raw_smiles: str,
    name_zh: Optional[str] = None,
    bp_k: Optional[float] = None,
    mp_k: Optional[float] = None,
    density: Optional[float] = None,
    pka: Optional[float] = None,
    color_rgb: int = 0xE8F2FF,
    fetch_pubchem: bool = False,
) -> str:
    mol = Chem.MolFromSmiles(raw_smiles)
    if mol is None:
        raise ValueError(f"RDKit 无法解析 SMILES: {raw_smiles}")

    can = Chem.MolToSmiles(mol, canonical=True, isomericSmiles=True)
    formula = rdMolDescriptors.CalcMolFormula(mol)
    est = estimate_missing_properties(mol)
    graph_2d = compute_graph_2d(mol)

    molar_mass = est["molar_mass"]
    logp = est["logp"]

    if fetch_pubchem and (bp_k is None or name_zh is None):
        pc = fetch_pubchem_props(can)
        time.sleep(0.22)
        if "molar_mass" in pc:
            molar_mass = float(pc["molar_mass"])
        if "logp" in pc:
            logp = float(pc["logp"])
        if bp_k is None and "bp_k" in pc:
            bp_k = float(pc["bp_k"])
        if name_zh is None and "name_en" in pc:
            name_zh = str(pc["name_en"])

    final_name = name_zh or formula
    final_bp = bp_k if bp_k is not None else est["bp_k"]
    final_mp = mp_k if mp_k is not None else est["mp_k"]
    final_density = density if density is not None else est["density"]

    cur.execute(
        """
        INSERT OR REPLACE INTO compounds
        (smiles, name_zh, formula, molar_mass, bp_k, mp_k, density, logp, pka, color_rgb, graph_2d)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (can, final_name, formula, molar_mass, final_bp, final_mp, final_density, logp, pka, color_rgb, graph_2d),
    )
    return can


def ensure_compound_exists(cur: sqlite3.Cursor, canonical_smiles: str, fetch_pubchem: bool) -> None:
    cur.execute("SELECT 1 FROM compounds WHERE smiles = ?", (canonical_smiles,))
    if cur.fetchone() is None:
        upsert_compound_from_smiles(cur, canonical_smiles, fetch_pubchem=fetch_pubchem)


def insert_reaction(cur: sqlite3.Cursor, rxn: dict, source: str, fetch_pubchem: bool = False, normalize=canonicalize_smiles) -> None:
    norm_reactants: Dict[str, float] = {}
    for s, coeff in rxn["reactants"].items():
        can = normalize(s)
        norm_reactants[can] = norm_reactants.get(can, 0.0) + float(coeff)
        ensure_compound_exists(cur, can, fetch_pubchem)

    norm_products: Dict[str, float] = {}
    for s, coeff in rxn["products"].items():
        can = normalize(s)
        norm_products[can] = norm_products.get(can, 0.0) + float(coeff)
        ensure_compound_exists(cur, can, fetch_pubchem)

    catalyst = rxn.get("catalyst")
    if catalyst and not catalyst.startswith(("acid:", "base:", "cat:")) and catalyst not in (
        "H+", "Pd/C", "Pd(PPh3)4", "Lindlar", "AlCl3", "FeBr3", "FeCl3", "CuCl", "CuBr", "CuCN", "CuI", "NaOH"
    ):
        if Chem.MolFromSmiles(catalyst) is not None:
            catalyst = canonicalize_smiles(catalyst)

    cur.execute(
        """
        INSERT INTO reactions
        (name, reactant_count, reactants_json, products_json, catalyst, water_sensitive,
         min_temp_k, max_temp_k, base_rate, yield_ratio, enthalpy_kj, releases_gas, source)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (
            rxn["name"],
            len(norm_reactants),
            json.dumps(norm_reactants, separators=(",", ":")),
            json.dumps(norm_products, separators=(",", ":")),
            catalyst,
            1 if rxn.get("water_sensitive", False) else 0,
            float(rxn.get("min_temp_k", 293.15)),
            float(rxn.get("max_temp_k", 423.15)),
            float(rxn.get("base_rate", 0.05)),
            float(rxn.get("yield_ratio", 0.85)),
            float(rxn.get("enthalpy_kj", -20.0)),
            1 if rxn.get("releases_gas", False) else 0,
            source,
        ),
    )
    reaction_id = cur.lastrowid
    cur.executemany(
        "INSERT OR IGNORE INTO reaction_reactants (reactant_smiles, reaction_id) VALUES (?, ?)",
        [(r_smiles, reaction_id) for r_smiles in norm_reactants.keys()],
    )


def import_reaction_smiles_csv(
    cur: sqlite3.Cursor,
    csv_path: Path,
    max_heavy_atoms: int = 18,
    limit: int = 20000,
) -> int:
    allowed_elements = {"C", "H", "O", "N", "S", "P", "F", "Cl", "Br", "I", "Na", "K", "Mg", "Li", "B", "Al", "Si"}
    imported = 0
    seen_keys = set()

    with csv_path.open("r", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            if imported >= limit:
                break
            rxn_smi = (row.get("reaction_smiles") or "").strip()
            if ">>" not in rxn_smi:
                continue
            lhs, rhs = rxn_smi.split(">>", 1)
            r_parts = [s for s in lhs.split(".") if s]
            p_parts = [s for s in rhs.split(".") if s]
            if not (1 <= len(r_parts) <= 3) or not (1 <= len(p_parts) <= 3):
                continue

            try:
                r_mols = [Chem.MolFromSmiles(s) for s in r_parts]
                p_mols = [Chem.MolFromSmiles(s) for s in p_parts]
                if any(m is None for m in r_mols + p_mols):
                    continue
                if any(m.GetNumHeavyAtoms() > max_heavy_atoms for m in r_mols + p_mols):
                    continue
                if any(a.GetSymbol() not in allowed_elements for m in r_mols + p_mols for a in m.GetAtoms()):
                    continue

                r_dict: Dict[str, float] = {}
                for m in r_mols:
                    s = Chem.MolToSmiles(m, canonical=True, isomericSmiles=True)
                    r_dict[s] = r_dict.get(s, 0.0) + 1.0
                p_dict: Dict[str, float] = {}
                for m in p_mols:
                    s = Chem.MolToSmiles(m, canonical=True, isomericSmiles=True)
                    p_dict[s] = p_dict.get(s, 0.0) + 1.0

                dedup_key = (tuple(sorted(r_dict.keys())), tuple(sorted(p_dict.keys())))
                if dedup_key in seen_keys or set(r_dict.keys()) == set(p_dict.keys()):
                    continue
                seen_keys.add(dedup_key)

                temp_k = float(row.get("temp_k") or 323.15)
                insert_reaction(
                    cur,
                    {
                        "name": row.get("name") or f"ORD有机反应 #{imported + 1}",
                        "reactants": r_dict,
                        "products": p_dict,
                        "catalyst": row.get("catalyst") or None,
                        "min_temp_k": max(253.15, temp_k - 30.0),
                        "max_temp_k": temp_k + 50.0,
                        "yield_ratio": float(row.get("yield") or 0.75),
                    },
                    source="ord",
                    fetch_pubchem=False,
                )
                imported += 1
            except Exception:
                continue
    return imported


def main() -> None:
    parser = argparse.ArgumentParser(description="构建 ChemLab Forge 1.20.1 离线 SQLite 反应数据库")
    parser.add_argument("-o", "--output", default="run/config/chemlab/reactions.db", help="输出的 SQLite 文件路径")
    parser.add_argument("--fetch-pubchem", action="store_true", help="对未知物性联网调用 PubChem 补全")
    parser.add_argument("--extra-json", type=Path, help="追加导入自定义反应 JSON 文件")
    parser.add_argument("--import-csv", type=Path, help="批量导入 ORD/USPTO 反应 SMILES CSV")
    parser.add_argument("--csv-limit", type=int, default=20000, help="CSV 最大导入条数")
    args = parser.parse_args()

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if out_path.exists():
        out_path.unlink()

    conn = sqlite3.connect(out_path)
    cur = conn.cursor()
    cur.executescript(SCHEMA_SQL)

    all_compounds = list(BUILTIN_COMPOUNDS) + list(EXTRA_COMPOUNDS)
    all_reactions = list(BUILTIN_REACTIONS) + list(EXTRA_REACTIONS)

    seen_smiles = set()
    for smi, name_zh, bp_k, mp_k, density, pka, color_rgb in all_compounds:
        mol = Chem.MolFromSmiles(smi)
        if mol is None:
            raise ValueError(f"内置化合物 SMILES 无效: {smi} ({name_zh})")
        can = Chem.MolToSmiles(mol, canonical=True, isomericSmiles=True)
        if can in seen_smiles:
            continue
        seen_smiles.add(can)
        upsert_compound_from_smiles(
            cur, can, name_zh=name_zh, bp_k=bp_k, mp_k=mp_k,
            density=density, pka=pka, color_rgb=color_rgb, fetch_pubchem=args.fetch_pubchem,
        )

    for rxn in all_reactions:
        insert_reaction(cur, rxn, source="builtin", fetch_pubchem=args.fetch_pubchem)

    from flask_rules import extend
    extend(cur, upsert_compound_from_smiles, insert_reaction)

    if args.extra_json and args.extra_json.exists():
        extra_list = json.loads(args.extra_json.read_text(encoding="utf-8"))
        for rxn in extra_list:
            insert_reaction(cur, rxn, source="extra_json", fetch_pubchem=args.fetch_pubchem)

    ord_count = 0
    if args.import_csv and args.import_csv.exists():
        ord_count = import_reaction_smiles_csv(cur, args.import_csv, limit=args.csv_limit)

    conn.commit()
    cur.execute("ANALYZE;")
    cur.execute("VACUUM;")

    c_cnt = cur.execute("SELECT COUNT(*) FROM compounds").fetchone()[0]
    r_cnt = cur.execute("SELECT COUNT(*) FROM reactions").fetchone()[0]
    idx_cnt = cur.execute("SELECT COUNT(*) FROM reaction_reactants").fetchone()[0]
    conn.close()

    size_kb = out_path.stat().st_size / 1024.0
    print(f"[完成] 生成 {out_path} ({size_kb:.1f} KB)")
    print(f"       化合物: {c_cnt} | 反应: {r_cnt} (其中 ORD CSV: {ord_count}) | 倒排索引项: {idx_cnt}")


if __name__ == "__main__":
    main()

