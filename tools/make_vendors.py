#!/usr/bin/env python3
"""Builds main/assets/vendors.txt: MAC prefixes of makers likely to be found in a home.

Usage: python3 -I make_vendors.py index.json vendors.txt
index.json comes from the npm package "oui-data" (BSD-2, IEEE MA-L, MA-M and MA-S lists).
Line format: "Name<TAB> 001122 AABBCCD 112233445 " - every prefix has a space on both sides,
so the app finds it with a plain text search. The names are also keys in Identify.kinds.
"""
import json
import re
import sys

# Short name -> pattern matched from the start of the registered name.
MAKERS = {
    # Phones and brands that make many things
    "Samsung": r"samsung elec(tronics|tro)",
    "Apple": r"apple, inc",
    "Xiaomi": r"(beijing )?xiaomi (communications|mobile|electronics)",
    "Huawei": r"huawei (technologies|device)",
    "Honor": r"honor device",
    "Oppo": r"guangdong oppo",
    "Realme": r"realme ",
    "OnePlus": r"oneplus ",
    "Vivo": r"vivo mobile",
    "Tecno": r"tecno mobile|shenzhen tecno technology",
    "Infinix": r"infinix ",
    "itel": r"itel mobile",
    "HMD": r"hmd global",
    "Nokia": r"nokia\b(?! (net product|wireless business|multimedia))",
    "Motorola": r"motorola (mobility|\(wuhan\))|motorola\(wuhan\)",
    "Google": r"google, inc|nest labs",
    "HTC": r"htc corp",
    "Meizu": r"meizu ",
    "Nothing": r"nothing technology",
    "Fairphone": r"fairphone",
    "Doogee": r"shenzhen doogee",
    "Alcatel": r"tct mobile",
    "Nubia": r"nubia ",
    "Lenovo": r"lenovo\b(?!emc)",
    "LG": r"lg (electronics|electornics|innotek)",
    "Sony": r"sony (corporation|home ent|visual|video)",
    "Sharp": r"sharp corp",
    "Panasonic": r"panasonic (corporation avc|appliances|entertainment)",
    "Amazon": r"amazon (technologies|\.com)|amazon\.com",
    "Microsoft": r"microsoft (corp|mobile)|microsoft$",
    "Meta": r"meta platforms",
    # Computers and Wi-Fi cards
    "Intel": r"intel corp",
    "AzureWave": r"azurewave",
    "Liteon": r"lite-?on (technology corp|technogy corp|network|communications)",
    "Hon Hai": r"hon hai|foxconn$|foxconn technology|cloud network technology|chongqing fugui",
    "Realtek": r"realtek ",
    "HP": r"hewlett packard$|hp inc",
    "Dell": r"dell inc|dell$|dell technologies",
    "Asus": r"asustek|asus network",
    "Acer": r"acer (inc|connect|computer|technologies)",
    "MSI": r"micro-star",
    "Gigabyte": r"giga-byte",
    "ASRock": r"asrock",
    "Compal": r"compal (information|electronics)",
    "Quanta": r"quanta computer",
    "Wistron": r"wistron (corporation|infoco)",
    "Pegatron": r"pegatron",
    "LCFC": r"lcfc",
    "ECS": r"elitegroup",
    "Clevo": r"clevo",
    "Fujitsu": r"fujitsu (limited|technology solutions|client)",
    "Toshiba": r"toshiba( corp.*| client.*|)$",
    "Raspberry Pi": r"raspberry pi",
    "Synology": r"synology",
    "QNAP": r"qnap",
    "Nvidia": r"nvidia",
    # TVs, players, speakers
    "TCL": r"tcl (king|technoly|operations|moka|yuxin)|shenzhen tcl new",
    "Hisense": r"(qingdao )?hisense (visual|electric|electronics|communications|broadband|smart)",
    "Skyworth": r"(shenzhen )?skyworth|shenzhen chuangwei",
    "Changhong": r"sichuan changhong",
    "Konka": r"konka group",
    "Vizio": r"vizio, inc",
    "Vestel": r"vestel ",
    "Philips TV": r"tp vision",
    "Roku": r"roku, inc",
    "Humax": r"humax",
    "Sonos": r"sonos,? inc",
    "Bose": r"bose corp",
    # Consoles and watches
    "PlayStation": r"sony (interactive|computer) ent",
    "Nintendo": r"nintendo",
    "Garmin": r"garmin int",
    "Fitbit": r"fitbit",
    "Amazfit": r"(anhui )?huami",
    # Printers
    "Brother": r"brother industries",
    "Canon": r"canon inc",
    "Epson": r"seiko epson",
    "Lexmark": r"lexmark",
    "Kyocera": r"kyocera (corporation|document)",
    "Ricoh": r"ricoh company",
    "Xerox": r"xerox corporation",
    "Konica Minolta": r"konica minolta",
    "Pantum": r"zhuhai pantum",
    # Cameras
    "Hikvision": r"hangzhou hikvision",
    "Ezviz": r"hangzhou ezviz",
    "Dahua": r"zhejiang dahua",
    "Uniview": r"zhejiang uniview",
    "Reolink": r"reolink",
    "Wyze": r"wyze",
    "Arlo": r"arlo technology",
    "Ring": r"ring llc",
    "Blink": r"blink by amazon",
    "Axis": r"axis communications",
    "Tiandy": r"tiandy",
    "Jovision": r"(jinan )?jovision",
    # Smart home
    "Tuya": r"tuya smart",
    "Espressif": r"espressif",
    "Shelly": r"shelly europe|allterco",
    "BroadLink": r"hangzhou broadlink|broadlink \(hang",
    "Meross": r"chengdu meross",
    "Philips Hue": r"signify|philips lighting",
    "WiZ": r"wiz (iot|connected)",
    "Aqara": r"lumi united",
    "Midea": r"(gd )?midea",
    "Gree": r"gree electric",
    "Haier": r"(qing ?dao )?haier( ?tech| telecom| intelligent| group|$)",
    "Roborock": r"beijing roborock",
    "Dreame": r"dreame ",
    "iRobot": r"irobot corp",
    "Dyson": r"dyson lim",
    # Routers
    "TP-Link": r"tp-link",
    "ZTE": r"zte corp|shanghai zte",
    "Tenda": r"tenda technology|shen ?zhen tenda",
    "D-Link": r"d-link",
    "MikroTik": r"routerboard|mikrotik",
    "Ubiquiti": r"ubiquiti",
    "Netgear": r"netgear",
    "Linksys": r"cisco-linksys|linksys|the linksys",
    "Belkin": r"belkin",
    "Mercusys": r"(shenzhen )?mercury communication|mercusys",
    "Fast": r"shenzhen fast technologies",
    "Totolink": r"totolink|zioncom",
    "Zyxel": r"zyxel",
    "Arcadyan": r"arcadyan",
    "Sagemcom": r"sagemcom",
    "Technicolor": r"technicolor|vantiva|thomson telecom",
    "Fritz": r"avm (audiovisuelles|gmbh)",
    "DrayTek": r"draytek",
    "Cudy": r"shenzhen cudy",
    "Netis": r"netis tech",
    "Ruijie": r"ruijie",
    "H3C": r"new h3c|hangzhou h3c",
    "FiberHome": r"fiberhome",
    "Buffalo": r"buffalo",
    "Edimax": r"edimax",
    "Sercomm": r"sercomm",
    "Gongjin": r"shengz?hen gongjin|shenzhen gongjin",
    "Askey": r"askey",
    "Eero": r"eero inc",
}


def main(source: str, target: str) -> None:
    with open(source, encoding="utf-8") as file:
        entries = json.load(file)
    rules = [(name, re.compile(pattern, re.I)) for name, pattern in MAKERS.items()]
    found = {name: [] for name in MAKERS}
    for prefix, text in entries.items():
        # Locally administered or multicast prefixes never identify a maker.
        if int(prefix[:2], 16) & 3:
            continue
        registered = text.split("\n")[0].strip()
        maker = next((name for name, rule in rules if rule.match(registered)), None)
        if maker:
            found[maker].append(prefix.upper())
    empty = [name for name, prefixes in found.items() if not prefixes]
    if empty:
        sys.exit(f"no prefix for: {', '.join(empty)}")
    with open(target, "w", encoding="utf-8", newline="\n") as file:
        for name, prefixes in found.items():
            file.write(f"{name}\t {' '.join(sorted(prefixes))} \n")
    print(len(found), "makers,", sum(map(len, found.values())), "prefixes")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
