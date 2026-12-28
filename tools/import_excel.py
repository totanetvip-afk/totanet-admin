#!/usr/bin/env python3
"""Import Mohamed's network workbook into the app seed JSON.

Usage: import_excel.py input.xlsx output.json counts.json
Never prints record values; only section/record/IP counts.
"""
import datetime
import hashlib
import json
import re
import sys

import openpyxl

IP_RE = re.compile(r"(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])")
HEADER_HINTS = ("إسم", "اسم", "نوع", "العنوان", "السيستم", "ip", "مكان", "الغرض", "المحط")


def fmt(v):
    if v is None:
        return ""
    if isinstance(v, bool):
        return "نعم" if v else "لا"
    if isinstance(v, float) and v.is_integer():
        return str(int(v))
    if isinstance(v, (datetime.datetime, datetime.date, datetime.time)):
        return v.isoformat()
    return re.sub(r"\s+", " ", str(v)).strip()


def valid_ip(s):
    parts = s.split(".")
    return len(parts) == 4 and all(p.isdigit() and 0 <= int(p) <= 255 and (p == "0" or not p.startswith("0") or len(p) == 1) for p in parts)


def extract_ips(fields):
    found = []
    for f in fields:
        for m in IP_RE.findall(f["v"]):
            if valid_ip(m) and m not in found:
                found.append(m)
    return found


def is_header(vals):
    joined = " ".join(vals).lower()
    return vals and vals[0].strip() == "م" and sum(h in joined for h in HEADER_HINTS) >= 2


def make_record(section, row_no, fields, group=""):
    fields = [f for f in fields if f["v"]]
    if group:
        fields = [{"k": "المجموعة", "v": group}] + fields
    if not fields:
        return None
    title = ""
    for key in ("إسم الجهاز", "اسم الجهاز", "إسم العميل", "اسم العميل", "السيستم", "الاسم"):
        for f in fields:
            if f["k"] == key and f["v"]:
                title = f["v"]
                break
        if title:
            break
    if not title:
        for f in fields:
            if f["k"] not in ("م", "الرقم", "المجموعة") and not valid_ip(f["v"]):
                title = f["v"]
                break
    if not title:
        title = "سجل " + str(row_no)
    rid = hashlib.sha1((section + "|" + str(row_no) + "|" + title).encode()).hexdigest()[:16]
    return {
        "id": rid,
        "section": section,
        "title": title,
        "fields": fields,
        "ips": extract_ips(fields),
        "favorite": False,
        "updated": 0,
    }


def parse_sheet(ws):
    rows = []
    for i, row in enumerate(ws.iter_rows(values_only=True), 1):
        vals = [fmt(v) for v in row]
        while vals and not vals[-1]:
            vals.pop()
        rows.append((i, vals))
    section = ws.title.strip()
    header_idx = None
    for idx, (_, vals) in enumerate(rows):
        if is_header(vals):
            header_idx = idx
            break
    records = []
    if header_idx is None:
        # Station sheets: a heading device row, then numbered name/IP rows.
        for row_no, vals in rows:
            nonempty = [v for v in vals if v]
            if not nonempty:
                continue
            if row_no < 5:
                fields = []
                if vals and vals[0]:
                    fields.append({"k": "إسم الجهاز", "v": vals[0]})
                for v in vals[1:]:
                    if v:
                        fields.append({"k": "IP" if valid_ip(v) else "ملاحظات", "v": v})
                rec = make_record(section, row_no, fields)
                if rec:
                    records.append(rec)
            else:
                name = vals[1] if len(vals) > 1 else ""
                ip = vals[2] if len(vals) > 2 else ""
                extra = [v for v in vals[3:] if v]
                if not name and not ip and not extra:
                    continue  # numbered blank placeholder
                fields = []
                if vals and vals[0]:
                    fields.append({"k": "الرقم", "v": vals[0]})
                if name:
                    fields.append({"k": "الاسم", "v": name})
                if ip:
                    fields.append({"k": "IP", "v": ip})
                for j, v in enumerate(extra, 1):
                    fields.append({"k": "بيانات إضافية " + str(j), "v": v})
                rec = make_record(section, row_no, fields)
                if rec:
                    records.append(rec)
        return section, records

    header = rows[header_idx][1]
    start = header_idx + 1
    sub = []
    if start < len(rows):
        nxt = rows[start][1]
        joined = " ".join(nxt).lower()
        if ("user" in joined or "pass" in joined) and sum(1 for v in nxt if v) <= 6:
            sub = nxt
            start += 1
    width = max([len(header), len(sub)] + [len(v) for _, v in rows[start:]] + [0])
    labels = []
    last_group = ""
    for c in range(width):
        h = header[c] if c < len(header) else ""
        s = sub[c] if c < len(sub) else ""
        if h:
            last_group = h
        if h and s and h.lower() != s.lower():
            label = h + " - " + s
        elif s:
            label = (last_group + " - " + s) if last_group and last_group.lower() != s.lower() else s
        elif h:
            label = h
        else:
            label = "حقل " + str(c + 1)
        if label == "م":
            label = "الرقم"
        # Disambiguate repeated labels while preserving meaning.
        base = label
        n = 2
        while label in labels:
            label = base + " (" + str(n) + ")"
            n += 1
        labels.append(label)

    group = ""
    for row_no, vals in rows[start:]:
        nonempty = [(c, v) for c, v in enumerate(vals) if v]
        if not nonempty:
            continue
        if [v for _, v in nonempty] == header[: len(nonempty)]:
            continue  # repeated header
        if len(nonempty) == 1 and not extract_ips([{"v": nonempty[0][1]}]):
            # Section divider inside a sheet, e.g. a device family heading.
            group = nonempty[0][1].strip("ـ ")
            continue
        fields = [{"k": labels[c], "v": v} for c, v in nonempty]
        # A row with only a serial number is an empty placeholder.
        if len(fields) == 1 and fields[0]["k"] == "الرقم":
            continue
        rec = make_record(section, row_no, fields, group)
        if rec:
            records.append(rec)
    return section, records


def main():
    src, out, counts_out = sys.argv[1], sys.argv[2], sys.argv[3]
    wb = openpyxl.load_workbook(src, data_only=True, read_only=True)
    sections = []
    records = []
    counts = {}
    for ws in wb.worksheets:
        section, recs = parse_sheet(ws)
        sections.append(section)
        records.extend(recs)
        counts[section] = {
            "records": len(recs),
            "ips": len({ip for r in recs for ip in r["ips"]}),
            "ip_refs": sum(len(r["ips"]) for r in recs),
        }
    data = {"version": 1, "sections": sections, "records": records, "recent": []}
    with open(out, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    summary = {
        "sections": len(sections),
        "records": len(records),
        "unique_ips": len({ip for r in records for ip in r["ips"]}),
        "ip_refs": sum(len(r["ips"]) for r in records),
        "per_section": counts,
    }
    with open(counts_out, "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=1)
    print(json.dumps({k: summary[k] for k in ("sections", "records", "unique_ips", "ip_refs")}, ensure_ascii=False))


if __name__ == "__main__":
    main()
