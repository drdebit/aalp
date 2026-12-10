#!/usr/bin/env python3
"""Does a primer move a simulated learner's debit/credit diagnostic?

  ./run_primer.py <primer.org> <out-dir> "<id>:<profile>:<AB|BA> ..."

Each learner: diagnostic form 1 (cold) -> reads the primer once and says
what they took from it -> diagnostic form 2. A separate grader scores
every answer 0-2 against the item's rubric. No gatekeeper: the pre-test
is the check on what the persona already brings.
"""
import json, os, sys, concurrent.futures as cf
import yaml
sys.path.insert(0, os.path.expanduser("~/.claude/skills/learner-lab"))
from learnerlab import profile as prof
from learnerlab.llm import Session, run_cost

HERE = os.path.dirname(os.path.abspath(__file__))
ANS = {"type": "object", "properties": {"answer": {"type": "string"}, "confidence": {"type": "integer", "minimum": 1, "maximum": 5}},
       "required": ["answer", "confidence"]}
READ = {"type": "object", "properties": {"takeaways": {"type": "string"}, "unclear": {"type": "string"}}, "required": ["takeaways", "unclear"]}
GRADE = {"type": "object", "properties": {"score": {"type": "integer", "minimum": 0, "maximum": 2}, "rationale": {"type": "string"},
                                          "misconceptions": {"type": "array", "items": {"type": "string"}}},
         "required": ["score", "rationale", "misconceptions"]}
GRADER = ("You grade short free-response accounting answers against a rubric, 0-2. Award a point only when the rubric's idea "
          "is actually present and correct. Do not reward length or hedging. List any wrong belief the answer shows. Output JSON only.")
PRE = "A question. Answer from whatever you know today, in your own words; 'I don't know' is fine, and a guess is fine if you say it is one.\n\nQuestion: "
POST = "A question, after the handout. Answer in your own words from what you now understand; say so if you are guessing.\n\nQuestion: "


def one(spec, primer, diag, out):
    sid, pname, order = spec.split(":")
    p = prof.load(os.path.join(HERE, "..", "profiles", pname + ".yaml"))
    d = os.path.join(out, sid); os.makedirs(d, exist_ok=True)
    if os.path.exists(os.path.join(d, "result.json")):   # finished in an earlier run
        return json.load(open(os.path.join(d, "result.json")))
    log = os.path.join(d, "llm_calls.jsonl")
    s = Session(p.get("model") or "haiku", prof.system_prompt(p, diag["blurb"]), name="student", log_path=log)
    g = Session("sonnet", GRADER, name="grader", log_path=log)
    rec = {"id": sid, "profile": p["name"], "order": order, "items": {}}
    def sit(form, intro, when):
        for it in diag["items"]:
            a, _ = s.ask(intro + it[form], schema=ANS)
            gr, _ = g.ask(f"QUESTION: {it[form]}\n\nRUBRIC (0-2): {it['rubric']}\n\nANSWER:\n{a.get('answer','')}\n\nGrade it.", schema=GRADE)
            rec["items"].setdefault(it["id"], {})[when] = {"form": form, **a, **gr}
    sit(order[0], PRE, "pre")
    rec["reading"], _ = s.ask("Here is a short handout. Read it once, carefully. Then say in your own words what you took from it, "
                              "and then, under the heading UNCLEAR, what if anything is still unclear to you.\n\n" + primer)
    sit(order[1], POST, "post")
    rec["cost_usd"], rec["cost_by_role"] = run_cost(log)
    json.dump(rec, open(os.path.join(d, "result.json"), "w"), indent=1)
    print(sid, "done", flush=True)
    return rec


def report(recs, diag, primer_path, out):
    ids = [it["id"] for it in diag["items"]]
    L = [f"#+TITLE: Primer experiment: {os.path.basename(primer_path)}", "",
         "Scores are 0-2 per item, before -> after the primer. Forms are counterbalanced (AB or BA).", "",
         "| Item | " + " | ".join(f"{r['id']} {r['profile']} ({r['order']})" for r in recs) + " | mean |", "|-"]
    for i in ids:
        cells = [f"{r['items'][i]['pre']['score']} -> {r['items'][i]['post']['score']}" for r in recs]
        pre = sum(r['items'][i]['pre']['score'] for r in recs) / len(recs); post = sum(r['items'][i]['post']['score'] for r in recs) / len(recs)
        L.append(f"| {i} | " + " | ".join(cells) + f" | {pre:.2f} -> {post:.2f} |")
    L.append("|-")
    tot = lambda r, w: sum(r['items'][i][w]['score'] for i in ids)
    L.append("| total (of %d) | " % (2 * len(ids)) + " | ".join(f"{tot(r,'pre')} -> {tot(r,'post')}" for r in recs) +
             f" | {sum(tot(r,'pre') for r in recs)/len(recs):.1f} -> {sum(tot(r,'post') for r in recs)/len(recs):.1f} |")
    L += ["", f"Cost: ${sum(r['cost_usd'] for r in recs):.2f} for {len(recs)} learners.", "", "* What each learner said was still unclear", ""]
    for r in recs:
        rd = r['reading']
        L.append(f"- {r['id']} {r['profile']}: " + (rd['unclear'] if isinstance(rd, dict) else rd.split("UNCLEAR")[-1].strip(" :*\n").replace("\n", " ")))
    L += ["", "* Post-test answers scored below 2", ""]
    for r in recs:
        for i in ids:
            x = r['items'][i]['post']
            if x['score'] < 2:
                L += [f"** {r['id']} {r['profile']}, {i} (form {x['form']}): {x['score']}", "", x['answer'].strip(), "", f"Grader: {x['rationale']}", ""]
    open(os.path.join(out, "report.org"), "w").write("\n".join(L) + "\n")


if __name__ == "__main__":
    primer_path, out, specs = sys.argv[1], sys.argv[2], sys.argv[3].split()
    primer = open(primer_path).read(); diag = yaml.safe_load(open(os.path.join(HERE, "diagnostic.yaml")))
    os.makedirs(out, exist_ok=True)
    with cf.ThreadPoolExecutor(len(specs)) as ex:
        recs = list(ex.map(lambda sp: one(sp, primer, diag, out), specs))
    report(recs, diag, primer_path, out)
    print("report:", os.path.join(out, "report.org"))
