#!/usr/bin/env python3
"""Deterministic Ratchet Wrench test garage and optional NHTSA vPIC model-name refresher.

All VINs, detailed specifications, histories, part numbers and prices are synthetic.
NHTSA matching is informational and never upgrades synthetic specifications to verified facts.
"""
from __future__ import annotations
import argparse, json, random, sys, urllib.parse, urllib.request
from datetime import date, timedelta
from pathlib import Path

ANCHOR = date(2026, 1, 1)
NHTSA = "https://vpic.nhtsa.dot.gov/api/vehicles"
# make, model, kind, start year, end year, fuel, drivetrain, body, illustrative engine profile
MODELS = [
("Toyota","Camry","car",2007,2025,"gasoline","FWD","sedan","2.5L I4 / 3.5L V6"),
("Toyota","Corolla","car",2008,2025,"gasoline","FWD","sedan","2.0L I4"),
("Toyota","Prius","car",2010,2025,"hybrid","FWD","hatchback","1.8L/2.0L hybrid"),
("Toyota","RAV4","car",2010,2025,"hybrid","AWD/FWD","SUV","2.5L hybrid / gasoline"),
("Toyota","Tacoma","car",2008,2025,"gasoline","RWD/4WD","pickup","2.7L/3.5L V6"),
("Honda","Civic","car",2008,2025,"gasoline","FWD","sedan/hatchback","2.0L/1.5T I4"),
("Honda","Accord","car",2008,2025,"hybrid","FWD","sedan","2.0L hybrid / 1.5T"),
("Honda","CR-V","car",2008,2025,"gasoline","FWD/AWD","SUV","1.5T/2.4L I4"),
("Honda","Gold Wing","motorcycle",2010,2025,"gasoline","shaft","touring motorcycle","1.8L flat-six"),
("Ford","F-150","car",2008,2025,"gasoline/diesel","RWD/4WD","pickup","2.7T/3.5T/5.0L"),
("Ford","Mustang","car",2008,2025,"gasoline","RWD","coupe","2.3T/5.0L"),
("Ford","Escape","car",2008,2025,"hybrid","FWD/AWD","SUV","1.5T/2.5L hybrid"),
("Ford","Bronco","car",2021,2025,"gasoline","4WD","SUV","2.3T/2.7T"),
("Chevrolet","Silverado 1500","car",2008,2025,"gasoline/diesel","RWD/4WD","pickup","2.7T/5.3L/6.2L"),
("Chevrolet","Equinox","car",2008,2025,"gasoline","FWD/AWD","SUV","1.5T/2.0T"),
("Chevrolet","Corvette","car",2008,2025,"gasoline","RWD","sports car","6.2L V8"),
("Nissan","Altima","car",2008,2025,"gasoline","FWD/AWD","sedan","2.5L/3.5L"),
("Nissan","Rogue","car",2008,2025,"gasoline","FWD/AWD","SUV","1.5T/2.5L"),
("Hyundai","Elantra","car",2008,2025,"gasoline","FWD","sedan","2.0L I4"),
("Hyundai","Tucson","car",2008,2025,"hybrid","FWD/AWD","SUV","2.5L / hybrid"),
("Kia","Forte","car",2010,2024,"gasoline","FWD","sedan","2.0L I4"),
("Kia","Sportage","car",2008,2025,"hybrid","FWD/AWD","SUV","2.5L / hybrid"),
("Subaru","Outback","car",2008,2025,"gasoline","AWD","wagon","2.5L/2.4T boxer"),
("Subaru","Crosstrek","car",2013,2025,"gasoline","AWD","crossover","2.0L/2.5L boxer"),
("Mazda","Mazda3","car",2008,2025,"gasoline","FWD/AWD","sedan/hatchback","2.0L/2.5L I4"),
("Mazda","CX-5","car",2013,2025,"gasoline","FWD/AWD","SUV","2.5L I4"),
("Lexus","RX 350","car",2008,2025,"gasoline/hybrid","FWD/AWD","SUV","2.4T/3.5L V6 / hybrid"),
("Lexus","RC 350","car",2015,2025,"gasoline","RWD/AWD","coupe","3.5L V6"),
("BMW","3 Series","car",2008,2025,"gasoline/diesel","RWD/AWD","sedan/wagon","2.0T/3.0T"),
("BMW","X5","car",2008,2025,"diesel","RWD/AWD","SUV","3.0L turbo-diesel inline-six (scenario)"),
("BMW","R 1250 GS","motorcycle",2019,2024,"gasoline","shaft","adventure motorcycle","1.25L boxer twin"),
("Mercedes-Benz","C-Class","car",2008,2025,"diesel","RWD/AWD","sedan/coupe","2.0L turbo-diesel I4 (scenario)"),
("Volkswagen","Golf","car",2008,2025,"diesel","FWD/AWD","hatchback","2.0L TDI diesel I4 (scenario)"),
("Volkswagen","Tiguan","car",2009,2025,"gasoline","FWD/AWD","SUV","2.0T I4"),
("Jeep","Wrangler","car",2008,2025,"gasoline/diesel/hybrid","4WD","SUV","2.0T/3.6L/4xe"),
("Jeep","Grand Cherokee","car",2008,2025,"gasoline/diesel/hybrid","RWD/4WD","SUV","3.6L/5.7L/4xe"),
("Ram","1500","car",2009,2025,"diesel","RWD/4WD","pickup","3.0L EcoDiesel V6 (scenario)"),
("GMC","Sierra 1500","car",2008,2025,"gasoline/diesel","RWD/4WD","pickup","2.7T/5.3L/6.2L"),
("Tesla","Model 3","car",2017,2025,"electric","RWD/AWD","sedan","battery-electric"),
("Tesla","Model Y","car",2020,2025,"electric","RWD/AWD","SUV","battery-electric"),
("Harley-Davidson","Street Glide","motorcycle",2008,2025,"gasoline","belt","touring motorcycle","Milwaukee-Eight / Twin Cam"),
("Yamaha","MT-07","motorcycle",2014,2025,"gasoline","chain","standard motorcycle","689cc parallel twin"),
("Kawasaki","Ninja 650","motorcycle",2008,2025,"gasoline","chain","sport motorcycle","649cc parallel twin"),
("Suzuki","V-Strom 650","motorcycle",2008,2025,"gasoline","chain","adventure motorcycle","645cc V-twin"),
("Ducati","Monster","motorcycle",2008,2025,"gasoline","chain","naked motorcycle","air/liquid-cooled L-twin"),
# Additional distinct models broaden make/model coverage to 120+ names.
("Toyota","Highlander","car",2008,2025,"hybrid","AWD/FWD","SUV","2.5L hybrid / 3.5L V6"),
("Toyota","Tundra","car",2008,2025,"gasoline","RWD/4WD","pickup","3.4T/5.7L V8"),
("Toyota","4Runner","car",2008,2025,"gasoline","4WD","SUV","4.0L V6"),
("Toyota","Sienna","car",2008,2025,"hybrid","FWD/AWD","minivan","2.5L hybrid"),
("Toyota","Venza","car",2009,2025,"hybrid","AWD/FWD","crossover","2.5L hybrid"),
("Toyota","Sequoia","car",2008,2025,"hybrid","4WD","SUV","3.4T hybrid V6"),
("Toyota","GR86","car",2017,2025,"gasoline","RWD","coupe","2.4L flat-four"),
("Toyota","Supra","car",2019,2025,"gasoline","RWD","sports car","2.0T/3.0T"),
("Toyota","bZ4X","car",2022,2025,"electric","FWD/AWD","SUV","battery-electric"),
("Honda","Pilot","car",2008,2025,"gasoline","FWD/AWD","SUV","3.5L V6"),
("Honda","Passport","car",2019,2025,"gasoline","FWD/AWD","SUV","3.5L V6"),
("Honda","Odyssey","car",2008,2025,"gasoline","FWD","minivan","3.5L V6"),
("Honda","HR-V","car",2016,2025,"gasoline","FWD/AWD","crossover","2.0L/1.5T I4"),
("Honda","Ridgeline","car",2008,2025,"gasoline","AWD","pickup","3.5L V6"),
("Honda","Fit","car",2008,2020,"gasoline","FWD","hatchback","1.5L I4"),
("Honda","Insight","car",2010,2022,"hybrid","FWD","sedan","1.5L hybrid"),
("Honda","Rebel 500","motorcycle",2017,2025,"gasoline","chain","cruiser motorcycle","471cc parallel twin"),
("Honda","CBR650R","motorcycle",2019,2025,"gasoline","chain","sport motorcycle","649cc inline-four"),
("Ford","Explorer","car",2008,2025,"gasoline","RWD/4WD","SUV","2.3T/3.0T/3.3L"),
("Ford","Bronco Sport","car",2021,2025,"gasoline","4WD","SUV","1.5T/2.0T"),
("Ford","Ranger","car",2008,2025,"gasoline/diesel","RWD/4WD","pickup","2.3T/2.7T"),
("Ford","Maverick","car",2022,2025,"hybrid","FWD/AWD","pickup","2.5L hybrid / 2.0T"),
("Ford","Edge","car",2008,2024,"gasoline","FWD/AWD","SUV","2.0T/2.7T"),
("Ford","Expedition","car",2008,2025,"gasoline","RWD/4WD","SUV","3.5T V6"),
("Ford","Transit","car",2015,2025,"gasoline","RWD/AWD","van","3.5L V6"),
("Ford","Fusion","car",2008,2020,"hybrid","FWD","sedan","2.5L/2.0L hybrid"),
("Ford","Focus","car",2008,2018,"gasoline","FWD","hatchback/sedan","2.0L I4"),
("Chevrolet","Tahoe","car",2008,2025,"gasoline/diesel","RWD/4WD","SUV","5.3L/6.2L V8"),
("Chevrolet","Suburban","car",2008,2025,"gasoline/diesel","RWD/4WD","SUV","5.3L/6.2L V8"),
("Chevrolet","Traverse","car",2009,2025,"gasoline","FWD/AWD","SUV","2.5T/3.6L V6"),
("Chevrolet","Trax","car",2013,2025,"gasoline","FWD/AWD","crossover","1.2T/1.4T"),
("Chevrolet","Malibu","car",2008,2025,"gasoline","FWD","sedan","1.5T/2.0T"),
("Chevrolet","Camaro","car",2008,2024,"gasoline","RWD","coupe/convertible","2.0T/3.6L/6.2L"),
("Chevrolet","Bolt EV","car",2017,2023,"electric","FWD","hatchback","battery-electric"),
("Chevrolet","Colorado","car",2008,2025,"gasoline","RWD/4WD","pickup","2.7T/3.6L"),
("Nissan","Sentra","car",2008,2025,"gasoline","FWD","sedan","2.0L I4"),
("Nissan","Pathfinder","car",2008,2025,"gasoline","FWD/4WD","SUV","3.5L V6"),
("Nissan","Murano","car",2008,2025,"gasoline","FWD/AWD","SUV","3.5L V6"),
("Nissan","Leaf","car",2011,2025,"electric","FWD","hatchback","battery-electric"),
("Nissan","Kicks","car",2018,2025,"gasoline","FWD/AWD","crossover","1.6L/2.0L I4"),
("Hyundai","Sonata","car",2008,2025,"hybrid","FWD","sedan","2.5L / 2.0L hybrid"),
("Hyundai","Santa Fe","car",2008,2025,"gasoline/hybrid","FWD/AWD","SUV","2.5T/3.5L"),
("Hyundai","Palisade","car",2020,2025,"gasoline","FWD/AWD","SUV","3.8L V6"),
("Hyundai","Kona","car",2018,2025,"electric","FWD/AWD","crossover","gasoline / battery-electric"),
("Hyundai","Ioniq 5","car",2022,2025,"electric","RWD/AWD","crossover","battery-electric"),
("Kia","Soul","car",2009,2025,"gasoline/electric","FWD","hatchback","2.0L / EV"),
("Kia","Sorento","car",2008,2025,"hybrid","FWD/AWD","SUV","2.5T / hybrid"),
("Kia","Telluride","car",2020,2025,"gasoline","FWD/AWD","SUV","3.8L V6"),
("Kia","Niro","car",2017,2025,"hybrid/electric","FWD","crossover","hybrid / battery-electric"),
("Kia","EV6","car",2022,2025,"electric","RWD/AWD","crossover","battery-electric"),
("Subaru","Forester","car",2008,2025,"gasoline","AWD","SUV","2.5L/2.0T boxer"),
("Subaru","Impreza","car",2008,2025,"gasoline","AWD","sedan/hatchback","2.0L/2.5L boxer"),
("Subaru","WRX","car",2008,2025,"gasoline","AWD","sedan","2.0T/2.5T boxer"),
("Subaru","Ascent","car",2019,2025,"gasoline","AWD","SUV","2.4T boxer"),
("Mazda","CX-30","car",2020,2025,"gasoline","FWD/AWD","crossover","2.5L I4"),
("Mazda","CX-50","car",2023,2025,"gasoline","AWD","SUV","2.5L/2.5T I4"),
("Mazda","MX-5 Miata","car",2008,2025,"gasoline","RWD","roadster","2.0L/2.5L I4"),
("Lexus","ES 350","car",2008,2025,"gasoline/hybrid","FWD","sedan","2.5L hybrid / 3.5L V6"),
("Lexus","IS 350","car",2008,2025,"gasoline","RWD/AWD","sedan","3.5L V6"),
("Lexus","NX 350","car",2015,2025,"hybrid","FWD/AWD","SUV","2.4T / hybrid"),
("Lexus","GX 460","car",2010,2023,"gasoline","4WD","SUV","4.6L V8"),
("BMW","5 Series","car",2008,2025,"gasoline/diesel/hybrid","RWD/AWD","sedan/wagon","2.0T/3.0T/4.4T"),
("BMW","X3","car",2008,2025,"gasoline/diesel","RWD/AWD","SUV","2.0T/3.0T"),
("BMW","X1","car",2013,2025,"gasoline","FWD/AWD","SUV","2.0T I4"),
("BMW","i4","car",2022,2025,"electric","RWD/AWD","sedan","battery-electric"),
("BMW","S 1000 RR","motorcycle",2009,2025,"gasoline","chain","sport motorcycle","999cc inline-four"),
("Mercedes-Benz","E-Class","car",2008,2025,"gasoline/diesel/hybrid","RWD/AWD","sedan/wagon","2.0T/3.0T"),
("Mercedes-Benz","GLC","car",2016,2025,"gasoline/hybrid","RWD/AWD","SUV","2.0T / plug-in hybrid"),
("Mercedes-Benz","GLE","car",2016,2025,"gasoline/diesel/hybrid","RWD/AWD","SUV","2.0T/3.0T/4.0T"),
("Volkswagen","Jetta","car",2008,2025,"gasoline/diesel","FWD","sedan","1.4T/1.8T/2.0T"),
("Volkswagen","Atlas","car",2018,2025,"gasoline","FWD/AWD","SUV","2.0T/3.6L V6"),
("Volkswagen","ID.4","car",2021,2025,"electric","RWD/AWD","SUV","battery-electric"),
("Jeep","Compass","car",2008,2025,"gasoline","FWD/4WD","SUV","2.0T/2.4L"),
("Jeep","Gladiator","car",2020,2025,"gasoline/diesel","4WD","pickup","3.6L/3.0L diesel"),
("Jeep","Cherokee","car",2008,2023,"gasoline","FWD/4WD","SUV","2.4L/3.2L V6"),
]
SERVICES = {
"car":[("oil_change","maintenance",2800,9500,1500,3500),("brake_pads","repair",9000,32000,12000,42000),
("tire_rotation","maintenance",0,2500,0,1500),("battery","repair",11000,26000,2500,9000),
("cabin_filter","maintenance",1200,4800,0,2500),("coolant","maintenance",3500,12000,4500,14000),
("spark_plugs","maintenance",3500,14000,6000,18000)],
"motorcycle":[("oil_change","maintenance",2500,8500,2500,9000),("chain_lube","maintenance",500,2500,0,1500),
("brake_pads","repair",4500,18000,5000,16000),("battery","repair",6500,19000,1500,6500),
("coolant","maintenance",1800,6500,2500,9000)]}

def years(start, end):
    return sorted({start, (start + end)//2, end})

def nhtsa_index(path):
    if not path:
        return {}, {"status":"not_checked"}
    try:
        p=json.loads(Path(path).read_text(encoding="utf-8"))
        index={k.casefold():({m.casefold() for m in v.get("models",[])} if v.get("status")=="ok" else None)
               for k,v in p.get("makes",{}).items()}
        return index, {"status":p.get("status","loaded"),"retrieved_at":p.get("retrieved_at"),"source":p.get("source")}
    except (OSError,ValueError,TypeError):
        return {}, {"status":"catalog_unavailable"}

def build_garage(count=120, seed=20261129, nhtsa_catalog=None):
    if count < 1 or count > len(MODELS)*3:
        raise ValueError(f"count must be between 1 and {len(MODELS)*3}")
    rng=random.Random(seed)
    nhtsa,nmeta=nhtsa_index(nhtsa_catalog)
    selected=[(row,years(row[3],row[4])[1]) for row in MODELS]
    selected += [(row,y) for row in MODELS for y in (years(row[3],row[4])[0],years(row[3],row[4])[2])]
    vehicles=[]
    for i,(row,year) in enumerate(selected[:count],1):
        make,model,kind,start,end,fuel,drive,body,engine=row
        mileage=rng.randint(8000,265000)
        if i%19==0: mileage=rng.randint(280000,420000)
        flags=[]
        vin=None if i%17==0 else "TEST"+f"{i:013d}"
        if vin is None: flags.append("missing_vin")
        if mileage>=280000: flags.append("high_mileage")
        if kind=="motorcycle": flags.append("motorcycle")
        if fuel=="electric": flags.append("electric")
        elif "hybrid" in fuel: flags.append("hybrid")
        elif "diesel" in fuel: flags.append("diesel_capable")
        if i%13==0: flags.append("missing_optional_specs")
        if i%23==0: flags.append("no_history")
        model_set=nhtsa.get(make.casefold()) if nhtsa else None
        model_match=None if model_set is None else model.casefold() in model_set
        v={"id":f"garage-{i:04d}","kind":kind,"year":year,"make":make,"model":model,
           "trim":"Synthetic test trim","nickname":f"TEST {i:03d}","vin":vin,"vin_is_synthetic":True,
           "current_mileage":mileage,"mileage_unit":"mi",
           "purchase_date":(ANCHOR-timedelta(days=rng.randint(400,4000))).isoformat(),
           "purchase_price_cents":rng.randint(900000,6500000),
           "specs":{"engine":{"value":engine,"source":"synthetic_test_profile"},
                    "fuel_type":{"value":fuel,"source":"synthetic_test_profile"},
                    "drive_type":{"value":drive,"source":"synthetic_test_profile"},
                    "body_style":{"value":body,"source":"synthetic_test_profile"}},
           "specification_provenance":"Synthetic scenario profile; not manufacturer-verified.",
           "identity_provenance":"Curated model scenario; optional NHTSA model-name match is separate.",
           "nhtsa_model_match":model_match,"scenario_flags":flags}
        entries=[]
        if "no_history" not in flags:
            services=SERVICES[kind]; n=rng.randint(2,6)
            start_miles=max(0,mileage-(n+2)*rng.randint(2500,6500))
            for j in range(n):
                key,ek,pmin,pmax,lmin,lmax=services[j%len(services)]
                parts=rng.randint(pmin,pmax) if pmax else 0
                labor=rng.randint(lmin,lmax) if lmax else 0
                other=rng.choice([0,0,0,rng.randint(500,3500)])
                pc=parts if rng.random()>.12 else None
                lc=labor if rng.random()>.12 else None
                oc=other if pc is not None or lc is not None else None
                total=sum(x or 0 for x in (pc,lc,oc)); override=False
                if i%9==0 and j==0: total=None; pc=lc=oc=None; flags.append("unitemized_cost")
                elif i%11==0 and j==0: total=0; pc=lc=oc=0
                elif j==1 and i%7==0: total+=875; override=True
                elif j==2 and i%5==0: pc=lc=oc=None
                miles=min(mileage,start_miles+j*max(1500,(mileage-start_miles)//max(1,n)))
                days=max(15,1500-j*(1200//max(1,n-1)))
                entries.append({"id":f"{v['id']}-entry-{j+1:02d}","kind":ek,"type_key":key,
                    "date":(ANCHOR-timedelta(days=days)).isoformat(),"mileage":miles,
                    "description":f"Synthetic {key.replace('_',' ')} scenario",
                    "parts_used":"Synthetic test parts; not a fitment recommendation.",
                    "parts_cost_cents":pc,"labor_cost_cents":lc,"other_cost_cents":oc,
                    "cost_cents":total,"total_override":override,"performed_by":"shop" if j%2 else "diy",
                    "shop_name":"Example Test Garage" if j%2 else "",
                    "parts":[{"name":key.replace("_"," ").title()+" component","brand":"TEST BRAND",
                              "part_number":f"TEST-{i:03d}-{j:02d}","origin":"aftermarket","quantity":1+j%2,
                              "unit_cost_cents":max(0,parts//(1+j%2))}],
                    "record_provenance":"Synthetic test record and illustrative cost; not a real invoice."})
        if any(e["cost_cents"]==0 for e in entries): flags.append("zero_cost_service")
        if any(e["cost_cents"] is None for e in entries): flags.append("no_cost_record")
        if i%10==0 and len(entries)>=2:
            entries[1]["date"]=entries[0]["date"]; flags.append("multiple_records_same_day")
        keys=("oil_change","brake_pads") if kind=="car" else ("oil_change","chain_lube")
        reminders=[{"id":f"{v['id']}-reminder-{j+1}","type_key":key,"title":key.replace("_"," ").title(),
                    "interval_miles":5000 if j==0 else 10000,"interval_months":6 if j==0 else 12,
                    "last_done_date":(ANCHOR-timedelta(days=240+j*80)).isoformat(),
                    "last_done_mileage":max(0,mileage-4000-j*2500),"enabled":True}
                   for j,key in enumerate(keys)]
        v["entries"]=entries; v["reminders"]=reminders
        v["odometer_readings"]=[{"date":(ANCHOR-timedelta(days=365)).isoformat(),"mileage":max(0,mileage-12000)},
                                {"date":ANCHOR.isoformat(),"mileage":mileage}]
        v["expected_total_cost_cents"]=sum(e["cost_cents"] or 0 for e in entries)
        vehicles.append(v)
    return {"schema_version":1,"dataset_name":"Ratchet Wrench Automated Test Garage",
            "anchor_date":ANCHOR.isoformat(),"seed":seed,"vehicle_count":len(vehicles),
            "provenance_notice":"VINs, detailed specs, service records, part numbers and prices are synthetic. NHTSA matching is informational only.",
            "nhtsa_catalog":nmeta,"vehicles":vehicles}

def refresh_nhtsa(output, timeout=20):
    result={"source":NHTSA,"retrieved_at":date.today().isoformat(),"status":"partial","makes":{},"errors":[]}
    for make in sorted({r[0] for r in MODELS}):
        url=f"{NHTSA}/GetModelsForMake/{urllib.parse.quote(make,safe='')}?format=json"
        req=urllib.request.Request(url,headers={"User-Agent":"RatchetWrench-TestGarage/1.0"})
        try:
            with urllib.request.urlopen(req,timeout=timeout) as response: payload=json.loads(response.read().decode())
            names=sorted({str(x.get("Model_Name","")).strip() for x in payload.get("Results",[]) if x.get("Model_Name")})
            result["makes"][make]={"models":names,"count":len(names),"status":"ok"}
        except (OSError,ValueError,TimeoutError) as exc:
            result["errors"].append({"make":make,"error":str(exc)[:300]})
            result["makes"][make]={"models":[],"count":0,"status":"error"}
    ok=sum(x["status"]=="ok" for x in result["makes"].values())
    result["status"]="ok" if ok==len(result["makes"]) else ("partial" if ok else "unavailable")
    Path(output).parent.mkdir(parents=True,exist_ok=True)
    Path(output).write_text(json.dumps(result,indent=2)+"\n",encoding="utf-8")
    return result

def validate(data, minimum=100):
    vs=data.get("vehicles",[])
    if len(vs)<minimum: raise ValueError(f"Expected at least {minimum} vehicles, found {len(vs)}")
    makes={v["make"] for v in vs}; kinds={v["kind"] for v in vs}
    fuels={v["specs"]["fuel_type"]["value"] for v in vs}
    if len(makes)<20: raise ValueError(f"Expected 20 manufacturers, found {len(makes)}")
    distinct_models={(v["make"],v["model"]) for v in vs}
    if len(distinct_models)<100: raise ValueError(f"Expected 100 distinct make/model combinations, found {len(distinct_models)}")
    if not {"car","motorcycle"}<=kinds: raise ValueError("Car and motorcycle scenarios are required")
    if not {"gasoline","hybrid","electric","diesel"}<=fuels: raise ValueError(f"Missing powertrain scenarios: {fuels}")
    if len({v["id"] for v in vs})!=len(vs): raise ValueError("Duplicate vehicle IDs")
    flags=set(); records=0; total_all=0
    for v in vs:
        flags.update(v["scenario_flags"]); subtotal=0
        if not v["vin_is_synthetic"]: raise ValueError(f"Missing synthetic VIN marker: {v['id']}")
        for e in v["entries"]:
            records+=1; cost=e["cost_cents"]
            if cost is not None: subtotal+=cost
            split=[e.get(k) for k in ("parts_cost_cents","labor_cost_cents","other_cost_cents")]
            if cost is not None and not e["total_override"] and any(x is not None for x in split):
                if cost!=sum(x or 0 for x in split): raise ValueError(f"Cost breakdown mismatch: {v['id']}/{e['id']}")
        if subtotal!=v["expected_total_cost_cents"]: raise ValueError(f"Vehicle total mismatch: {v['id']}")
        total_all+=subtotal
    required={"missing_vin","high_mileage","motorcycle","electric","hybrid","zero_cost_service","no_history",
              "unitemized_cost","multiple_records_same_day"}
    if required-flags: raise ValueError(f"Missing edge cases: {sorted(required-flags)}")
    return {"vehicles":len(vs),"manufacturers":len(makes),"distinct_models":len({(v["make"],v["model"]) for v in vs}),"vehicle_types":sorted(kinds),
            "powertrains":sorted(fuels),"maintenance_and_repair_records":records,
            "expected_total_cost_cents":total_all,"edge_cases":sorted(flags),
            "nhtsa_catalog_status":data.get("nhtsa_catalog",{}).get("status","not_checked")}

def main():
    p=argparse.ArgumentParser(description=__doc__); sub=p.add_subparsers(dest="cmd",required=True)
    g=sub.add_parser("generate"); g.add_argument("--count",type=int,default=120); g.add_argument("--seed",type=int,default=20261129)
    g.add_argument("--output",required=True); g.add_argument("--nhtsa-catalog")
    n=sub.add_parser("refresh-nhtsa"); n.add_argument("--output",required=True)
    c=sub.add_parser("validate"); c.add_argument("--input",required=True); c.add_argument("--minimum",type=int,default=100); c.add_argument("--report")
    a=p.parse_args()
    try:
        if a.cmd=="refresh-nhtsa":
            r=refresh_nhtsa(a.output); print(json.dumps({"status":r["status"],"makes_ok":sum(x["status"]=="ok" for x in r["makes"].values()),"makes_total":len(r["makes"]),"errors":r["errors"]},indent=2))
            return 0 if r["status"]!="unavailable" else 2
        if a.cmd=="generate":
            d=build_garage(a.count,a.seed,a.nhtsa_catalog); Path(a.output).parent.mkdir(parents=True,exist_ok=True)
            Path(a.output).write_text(json.dumps(d,indent=2)+"\n",encoding="utf-8"); print(f"Generated {len(d['vehicles'])} vehicles: {a.output}"); return 0
        d=json.loads(Path(a.input).read_text(encoding="utf-8")); report=validate(d,a.minimum); print(json.dumps(report,indent=2))
        if a.report: Path(a.report).write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
        return 0
    except (OSError,ValueError,KeyError,TypeError) as exc:
        print(f"Test garage error: {exc}",file=sys.stderr); return 1

if __name__=="__main__": raise SystemExit(main())
