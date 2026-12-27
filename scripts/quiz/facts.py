"""Puts together the quiz facts from Wikidata (CC0) and checks them. Usage: facts.py OUT [folder with kept answers]"""
import json, os, re, sys, time, urllib.parse, urllib.request
from collections import defaultdict

AGENT = "ArchiOS-Quiz/1.0 (https://github.com/4rch00/Archi-OS; weekly question list)"
ENDPOINTS = ["https://query-next.wikidata.org/sparql", "https://query.wikidata.org/sparql"]
PREFIX = """PREFIX wd: <http://www.wikidata.org/entity/> PREFIX wdt: <http://www.wikidata.org/prop/direct/>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> PREFIX wikibase: <http://wikiba.se/ontology#>
"""

# name, category, family, question, question the other way round, pattern (?x: the thing asked about, ?y: the answer),
# how well known at least (in how many languages Wikipedia writes about it), whether the answer is a year
TABLES = [
    ("capital", "Geografie", "Hauptstadt", "Was ist die Hauptstadt von %?", "Welches Land hat die Hauptstadt %?", "?x wdt:P31 wd:Q3624078; wdt:P36 ?y.", 150, False),
    ("continent", "Geografie", "Kontinent", "Auf welchem Kontinent liegt %?", "", "?x wdt:P31 wd:Q3624078; wdt:P30 ?y.", 150, False),
    ("mountain", "Geografie", "Berg", "In welchem Land liegt der Berg %?", "", "?x wdt:P31 wd:Q8502; wdt:P17 ?y.", 45, False),
    ("city", "Geografie", "Stadt", "In welchem Land liegt die Stadt %?", "", "?x wdt:P31 wd:Q1549591; wdt:P17 ?y.", 110, False),
    ("place_at", "Österreich", "Ort", "In welchem Bundesland liegt %?", "", "?x wdt:P31 wd:Q667509; wdt:P131/wdt:P131 ?y. ?y wdt:P31 wd:Q261543.", 38, False),
    ("element", "Wissenschaft", "Element", "Welches Element hat das chemische Zeichen %?", "", "SYMBOL", 60, False),
    ("film_by", "Film & Serien", "Regie", "Wer führte Regie bei „%“?", "", "?x wdt:P31 wd:Q11424; wdt:P57 ?y.", 65, False),
    ("film_year", "Film & Serien", "Filmjahr", "Aus welchem Jahr ist der Film „%“?", "", "?x wdt:P31 wd:Q11424; wdt:P577 ?d.", 75, True),
    ("song_by", "Musik", "Lied", "Von wem ist das Lied „%“?", "", "?x wdt:P31 wd:Q134556; wdt:P175 ?y.", 32, False),
    ("album_by", "Musik", "Album", "Von wem ist das Album „%“?", "", "?x wdt:P31 wd:Q482994; wdt:P175 ?y.", 45, False),
    ("band_from", "Musik", "Band", "Aus welchem Land kommt die Band %?", "", "?x wdt:P31 wd:Q5741069; wdt:P495 ?y.", 45, False),
    ("book_by", "Allgemein", "Buch", "Wer schrieb „%“?", "", "?x wdt:P31 wd:Q7725634; wdt:P50 ?y.", 45, False),
    ("company_from", "Allgemein", "Firma", "Aus welchem Land kommt die Firma %?", "", "?x wdt:P31 wd:Q4830453; wdt:P17 ?y.", 65, False),
    ("painting_by", "Geschichte", "Kunstwerk", "Wer malte „%“?", "", "?x wdt:P31 wd:Q3305213; wdt:P170 ?y.", 28, False),
    ("battle_year", "Geschichte", "Jahr", "In welchem Jahr war das: %?", "", "?x wdt:P31 wd:Q178561; wdt:P585 ?d.", 55, True),
    ("game_by", "Technik & Games", "Spielefirma", "Welche Firma entwickelte „%“?", "", "?x wdt:P31 wd:Q7889; wdt:P178 ?y.", 32, False),
    ("game_year", "Technik & Games", "Spieljahr", "In welchem Jahr erschien das Spiel „%“?", "", "?x wdt:P31 wd:Q7889; wdt:P577 ?d.", 40, True),
    ("club_from", "Sport", "Verein", "In welchem Land spielt der Fußballverein %?", "", "?x wdt:P31 wd:Q476028; wdt:P17 ?y.", 50, False),
    ("player_from", "Sport", "Fußballer", "Für welches Land spielt oder spielte % Fußball?", "", "?x wdt:P106 wd:Q937857; wdt:P1532 ?y.", 75, False),
]


# Names that are the same in every language stand under "mul" only ("Lady Gaga").
LABEL = 'FILTER(LANG(?{0})="de" || LANG(?{0})="mul")'


def sparql(pattern, fame, year):
    if pattern == "SYMBOL":
        body = f'?x wdt:P31 wd:Q11344; wdt:P246 ?a; wikibase:sitelinks ?n. ?x rdfs:label ?b. {LABEL.format("b")}'
        extra = '(STR(?x) AS ?y) (LANG(?b) AS ?bl)'
    elif year:
        body = f'{pattern} BIND(STR(YEAR(?d)) AS ?b) ?x wikibase:sitelinks ?n; rdfs:label ?a. {LABEL.format("a")}'
        extra = '(LANG(?a) AS ?al)'
    else:
        body = f'{pattern} ?x wikibase:sitelinks ?n; rdfs:label ?a. {LABEL.format("a")} ?y rdfs:label ?b. {LABEL.format("b")}'
        extra = '?y (LANG(?a) AS ?al) (LANG(?b) AS ?bl)'
    return PREFIX + f"SELECT ?x ?a ?b ?n {extra} WHERE {{ {body} FILTER(?n >= {fame}) }} LIMIT 20000"


def ask(query):
    trouble = None
    for endpoint in ENDPOINTS:
        for wait in (0, 20, 60):
            time.sleep(wait)
            try:
                request = urllib.request.Request(endpoint, urllib.parse.urlencode({"query": query}).encode(), {
                    "User-Agent": AGENT, "Accept": "application/sparql-results+json", "Content-Type": "application/x-www-form-urlencoded",
                })
                with urllib.request.urlopen(request, timeout=90) as answer:
                    return json.load(answer)["results"]["bindings"]
            except urllib.error.HTTPError as e:
                trouble = e
                # Not wanted there: the other address, not once more.
                if e.code in (400, 401, 403, 404):
                    break
            except Exception as e:
                trouble = e
    raise trouble


def clean(text):
    text = re.sub(r"\s+", " ", text).strip()
    return text if text and not re.search(r"[;=\t%]|^Q\d+$", text) else None


BRITAIN = {"England", "Schottland", "Wales", "Nordirland"}


def names(rows, thing, name, language):
    """One name for everything: the German one before the one for all languages."""
    best = {}
    for row in rows:
        key, text = row.get(thing, row[name])["value"], clean(row[name]["value"])
        german = row.get(language, {}).get("value", "de") == "de"
        if text and (key not in best or german):
            best[key] = text
    return best


def facts(rows, year, football=False):
    """Only what has exactly one answer, and only names that stand for one thing."""
    asked, given = names(rows, "x", "a", "al"), names(rows, "y", "b", "bl")
    answers, fame, things = defaultdict(set), {}, defaultdict(set)
    for row in rows:
        x = row.get("x", row["a"])["value"]
        a, b = asked.get(x), row["b"]["value"] if year else given.get(row.get("y", row["b"])["value"])
        if not a or not b:
            continue
        # In football England plays on its own, everywhere else it is one country.
        answers[a].add("Vereinigtes Königreich" if b in BRITAIN and not football else b)
        things[a].add(x)
        fame[a] = max(fame.get(a, 0), int(float(row["n"]["value"])))
    found = []
    for a, bs in answers.items():
        # A film has a date for every country: the first one counts.
        b = min(bs) if year else next(iter(bs))
        if (len(bs) > 1 and not year) or len(things[a]) > 1 or len(a) > 40 or len(b) > 32:
            continue
        if re.search(r"verschiedene|unbekannt|anonym|diverse", b, re.I) or (year and not re.fullmatch(r"\d{3,4}", b)):
            continue
        # The answer must not stand in the question ("Stadt Luxemburg", "FC Barcelona").
        if b.lower() in a.lower() or a.lower() in b.lower():
            continue
        found.append((a, b, fame[a]))
    return sorted(found, key=lambda f: (-f[2], f[0]))


def lines(table, found):
    name, category, family, question, back, _, _, _ = table
    if back and len({b for _, b, _ in found}) != len(found):
        back = ""
    # The best known third is easy, the least known one hard.
    size = -(-len(found) // 3)
    for level in (1, 2, 3):
        part = found[(level - 1) * size:level * size]
        if len({b for _, b, _ in part}) >= 4:
            yield "\t".join([category, str(level), family, question, back, "; ".join(f"{a}={b}" for a, b, _ in part)])


def main(out, kept=None):
    result, total, missing = [], 0, []
    for table in TABLES:
        try:
            if kept:
                with open(os.path.join(kept, table[0] + ".json"), encoding="utf-8") as f:
                    rows = json.load(f)
            else:
                rows = ask(sparql(table[5], table[6], table[7]))
                time.sleep(3)
            found = facts(rows, table[7], table[0] == "player_from")
            result += lines(table, found)
            total += len(found)
            print(f"{table[0]}: {len(found)} · {'; '.join(f'{a} = {b}' for a, b, _ in found[:4])}")
        except Exception as e:
            missing.append(table[0])
            print(f"{table[0]}: {e}")
    # Rather last week's list than half a one.
    if not kept and (total < 1500 or len(missing) > len(TABLES) // 3):
        sys.exit(f"Only {total} facts, missing: {missing}")
    with open(out, "w", encoding="utf-8") as f:
        f.write("# Fakten aus Wikidata, CC0\n" + "\n".join(result) + "\n")
    print(f"{total} facts, missing: {missing}")


if __name__ == "__main__":
    main(*sys.argv[1:])
