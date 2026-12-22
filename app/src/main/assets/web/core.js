/* Sublime Mobile — noyau logique (compréhension, mémoire, conversation).
 * Aucune dépendance au DOM : testable sous Node et utilisable dans le navigateur.
 * Règle : ce module ne décide JAMAIS seul d'une action destructive —
 * il renvoie une demande de confirmation que l'interface doit poser à l'utilisateur.
 */
(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory();
  else root.SublimeCore = factory();
})(typeof self !== "undefined" ? self : this, function () {
  "use strict";

  var VERSION = "1.1";
  var HISTORY_KEY = "sublime_history";
  var FACTS_KEY = "sublime_facts";
  var HISTORY_MAX = 100;

  /* ---------- Normalisation ---------- */

  // Minuscules sans accents, apostrophes -> espace, MÊME LONGUEUR que l'original
  // (permet de découper le texte d'origine aux mêmes positions et de garder la casse).
  function fold(text) {
    var out = "";
    var chars = Array.from(String(text).normalize("NFC"));
    for (var i = 0; i < chars.length; i++) {
      var ch = chars[i];
      var base = ch.normalize("NFKD").replace(/[\u0300-\u036f]/g, "").toLowerCase();
      if (base.length !== ch.length) base = ch;
      if ("’‘`´'-–—".indexOf(ch) !== -1) base = " ";
      out += base;
    }
    return out;
  }

  function normalize(text) {
    return fold(text).replace(/[^\p{L}\p{N}_\s]/gu, " ").replace(/\s+/g, " ").trim();
  }

  function stripPoliteness(n) {
    n = n.replace(/^sublime /, "");
    var prev;
    do {
      prev = n;
      n = n.replace(/ (?:s il te plait|s il vous plait|stp|svp|please|merci)$/, "");
    } while (n !== prev);
    return n.trim();
  }

  function keyOf(label) {
    var k = normalize(label), prev;
    do {
      prev = k;
      k = k.replace(/^(?:mon|ma|mes|ton|ta|tes|le|la|les|l|un|une|des|du|de)\s+/, "");
    } while (k !== prev);
    return k || normalize(label);
  }

  var SENSITIVE = [
    /mot de passe|password|mdp|code pin|\bpin\b|cvv|iban|numero de carte|code secret/,
    /(?:\d[ -]?){13,19}/
  ];
  function looksSensitive(text) {
    var f = fold(text);
    for (var i = 0; i < SENSITIVE.length; i++) if (SENSITIVE[i].test(f)) return true;
    return false;
  }

  /* ---------- Compréhension ---------- */

  function Intent(name, params, confidence) {
    return { name: name, params: params || {}, confidence: confidence == null ? 1 : confidence };
  }

  // Extrait la fin de texte capturée par le groupe 1 dans l'original (casse conservée).
  function tail(m, raw) {
    var end = m[0].replace(/\s+$/, "").length;
    return raw.slice(end - m[1].length, end).trim();
  }

  var APPS_HINT = "aide, heure, date, infos, mémoire, retiens que…, que sais-tu sur…, oublie…, efface la conversation";
  var SAMPLES = ["aide", "heure", "date", "infos", "memoire", "retiens que", "que sais tu sur", "oublie", "efface la conversation", "stop"];

  function levenshtein(a, b) {
    var prev = [], cur, i, j;
    for (j = 0; j <= b.length; j++) prev[j] = j;
    for (i = 1; i <= a.length; i++) {
      cur = [i];
      for (j = 1; j <= b.length; j++) {
        cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
      }
      prev = cur;
    }
    return prev[b.length];
  }

  function suggest(n) {
    var first = n.split(" ")[0], best = null, bestD = 99;
    SAMPLES.forEach(function (s) {
      var d = Math.min(levenshtein(n, s), levenshtein(first, s.split(" ")[0]));
      if (d < bestD) { bestD = d; best = s; }
    });
    return bestD <= Math.max(2, Math.floor(first.length * 0.4)) ? best : null;
  }

  function parse(text) {
    var raw = String(text == null ? "" : text).normalize("NFC").trim();
    var f = fold(raw);
    var n = stripPoliteness(normalize(raw));
    var m, rest;
    if (!n) return Intent("vide");

    if (/^(?:stop|arrete|arrete toi|stoppe|silence|tais toi)$/.test(n)) return Intent("stop");

    // Commandes ancrées au début : elles passent AVANT la détection de négation,
    // pour que « retiens que je ne mange pas de porc » soit bien mémorisé.
    m = f.match(/^\s*(?:retiens|memorise|enregistre en memoire|souviens toi|rappelle toi)(?:\s+que|\s+qu)?\s+(.+?)\s*$/) ||
        f.match(/^\s*note\s+que\s+(.+?)\s*$/);
    if (m) {
      rest = tail(m, raw);
      var restF = fold(rest);
      var s = restF.match(/\s+(?:est|sont|=|:|vaut|etait|c est)\s+/);
      var label, value;
      if (s) { label = rest.slice(0, s.index).trim(); value = rest.slice(s.index + s[0].length).trim(); }
      else { label = rest; value = rest; }
      if (!label || !value) return Intent("inconnu", { suggestion: "retiens que" }, 0);
      return Intent("memoriser", { label: label, key: keyOf(label), value: value });
    }

    m = f.match(/^\s*(?:oublie|supprime de la memoire|efface de la memoire)\s+(?:que\s+|qu\s+)?(.+?)\s*$/);
    if (m) {
      rest = tail(m, raw);
      if (/^(?:tout|toute la memoire|toute ma memoire|tout ce que tu sais|tout ce que je t ai dit)$/.test(normalize(rest))) {
        return Intent("oublier_tout");
      }
      return Intent("oublier", { query: rest });
    }

    if (/^(?:rappelle moi|previens moi|reveille moi)\s+(?:de |d |a |dans |demain|ce soir|\d)/.test(n)) {
      return Intent("rappel");
    }
    m = f.match(/^\s*(?:rappelle moi|que sais tu(?: sur| de| a propos de)?|qu est ce que tu sais(?: sur| de| a propos de)?|cherche (?:dans|en) (?:la |ma |ta )?memoire|recherche (?:dans|en) (?:la |ma |ta )?memoire)\s*(.*)$/);
    if (m && !/^(?:que sais tu faire|qu est ce que tu sais faire)$/.test(n)) {
      var q = m[1] ? raw.slice(raw.length - m[1].length).trim() : "";
      return Intent("rappeler", { query: q });
    }
    if (/^(?:ma |la |ta )?memoire$|^(?:liste|affiche|montre)(?: moi)? (?:la |ma |ta |toute la )?memoire$/.test(n)) {
      return Intent("rappeler", { query: "" });
    }

    if (/^(?:efface|effacer|vide|supprime|nettoie)(?: moi)? (?:la |cette |ma )?(?:conversation|discussion|historique|memoire)$/.test(n) ||
        n === "efface tout l historique" || n === "reinitialise la conversation") {
      // « effacer mémoire » efface la CONVERSATION (comportement de la V1, conservé).
      return Intent("effacer_conversation");
    }

    // Négation : on n'exécute rien et on le dit.
    if (/\b(?:ne|n)\s+(?:\w+\s+){0,3}?(?:pas|jamais|plus)\b/.test(n)) return Intent("negation");

    if (/^(?:aide|help|commandes?|menu|que sais tu faire|qu est ce que tu sais faire)$/.test(n)) return Intent("aide");
    if (/^(?:quelle heure est il|il est quelle heure|quelle est l heure|donne moi l heure|dis moi l heure|l heure|heure|heure actuelle)$/.test(n)) return Intent("heure");
    if (/^(?:quelle est la date|la date|date|quel jour sommes nous|quel jour est on|on est quel jour|date d aujourd hui|quelle est la date d aujourd hui|quel jour est il)$/.test(n)) return Intent("date");
    if (/^(?:infos?|informations?|infos? systeme|info sur sublime|a propos)$/.test(n)) return Intent("infos");

    return Intent("inconnu", { suggestion: suggest(n) }, 0);
  }

  /* ---------- Stockage sûr ---------- */

  function SafeStorage(storage) {
    var mem = {};
    var persistent = false;
    if (storage) {
      try {
        storage.setItem("__sublime_probe", "1");
        storage.removeItem("__sublime_probe");
        persistent = true;
      } catch (e) { persistent = false; }
    }
    return {
      persistent: function () { return persistent; },
      get: function (k) {
        try { if (persistent) return storage.getItem(k); } catch (e) { persistent = false; }
        return Object.prototype.hasOwnProperty.call(mem, k) ? mem[k] : null;
      },
      set: function (k, v) {
        mem[k] = v;
        try { if (persistent) storage.setItem(k, v); } catch (e) { persistent = false; }
      }
    };
  }

  function validHistory(x) {
    return Array.isArray(x) && x.every(function (e) {
      return e && (e.role === "user" || e.role === "bot") && typeof e.text === "string";
    });
  }
  function validFacts(x) {
    return Array.isArray(x) && x.every(function (e) {
      return e && typeof e.key === "string" && typeof e.label === "string" && typeof e.value === "string";
    });
  }

  /* ---------- Moteur ---------- */

  var JOURS = ["dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi"];
  var MOIS = ["janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre"];
  function p2(x) { return (x < 10 ? "0" : "") + x; }

  function createEngine(opts) {
    opts = opts || {};
    var store = SafeStorage(opts.storage || null);
    var now = opts.now || function () { return new Date(); };
    var warnings = [];
    var history = [];
    var facts = [];

    function load(key, valid, label) {
      var raw = store.get(key);
      if (raw == null) return [];
      try {
        var v = JSON.parse(raw);
        if (!valid(v)) throw new Error("format");
        return v;
      } catch (e) {
        store.set(key + "_corrompu", raw); // on garde une copie pour ne rien perdre
        store.set(key, "[]");
        warnings.push(label + " était illisible : elle a été réinitialisée (copie conservée).");
        return [];
      }
    }
    history = load(HISTORY_KEY, validHistory, "La conversation enregistrée");
    facts = load(FACTS_KEY, validFacts, "La mémoire enregistrée");
    if (!store.persistent()) {
      warnings.push("Stockage du navigateur indisponible : la conversation et la mémoire seront perdues à la fermeture.");
    }

    function saveHistory() {
      if (history.length > HISTORY_MAX) history = history.slice(-HISTORY_MAX);
      store.set(HISTORY_KEY, JSON.stringify(history));
    }
    function saveFacts() { store.set(FACTS_KEY, JSON.stringify(facts)); }
    function push(role, text) { history.push({ role: role, text: text }); saveHistory(); }

    function stamp() { return now().toISOString(); }

    function findFacts(query) {
      var k = keyOf(query);
      var exact = facts.filter(function (f) { return f.key === k; });
      if (exact.length) return exact;
      return searchFacts(query);
    }
    var STOP = /^(?:de|la|le|les|l|sur|mon|ma|mes|du|des|un|une|a|propos)$/;
    function searchFacts(query) {
      var toks = normalize(query).split(" ").filter(function (t) { return t && !STOP.test(t); });
      if (!toks.length) return facts.slice();
      return facts.filter(function (f) {
        var hay = normalize(f.label + " " + f.value);
        return toks.every(function (t) { return hay.indexOf(t) !== -1; });
      });
    }
    function listLines(list) {
      return list.map(function (f) { return "• " + f.label + " : " + f.value; }).join("\n");
    }

    function out(kind, text, pending) { return { kind: kind, text: text || "", pending: pending || null }; }

    function execute(intent) {
      var p = intent.params, d, rows;
      switch (intent.name) {
        case "memoriser": {
          var ex = facts.filter(function (f) { return f.key === p.key; })[0];
          if (ex) {
            if (ex.value === p.value && ex.label === p.label) return out("reply", "Je le savais déjà : « " + ex.label + " » → " + ex.value + ".");
            ex.history = (ex.history || []).concat([{ value: ex.value, replaced: stamp() }]).slice(-20);
            var old = ex.value;
            ex.value = p.value; ex.label = p.label; ex.updated = stamp();
            saveFacts();
            return out("reply", "Mis à jour : « " + p.label + " » → " + p.value + " (avant : " + old + ").");
          }
          facts.push({ key: p.key, label: p.label, value: p.value, created: stamp(), updated: stamp(), history: [] });
          saveFacts();
          return out("reply", "C'est noté : « " + p.label + " » → " + p.value + ".");
        }
        case "rappeler":
          rows = p.query ? searchFacts(p.query) : facts.slice();
          if (!rows.length) {
            return out("reply", p.query ? "Je n'ai rien en mémoire sur « " + p.query + " »." : "La mémoire est vide. Dis-moi par exemple : « retiens que mon anniversaire est le 10 décembre ».");
          }
          return out("reply", (p.query ? "Voici ce que je sais :\n" : "Ma mémoire (" + rows.length + ") :\n") + listLines(rows));
        case "oublier":
          facts = facts.filter(function (f) { return f.key !== p.targetKey; });
          saveFacts();
          return out("reply", "Oublié : « " + p.targetLabel + " ».");
        case "oublier_tout": {
          var n = facts.length;
          facts = []; saveFacts();
          return out("reply", n + " élément(s) oublié(s). La mémoire est vide.");
        }
        case "effacer_conversation":
          history = [];
          push("bot", "Conversation effacée. Ta mémoire (« retiens que… ») est conservée.");
          return out("cleared", "Conversation effacée. Ta mémoire (« retiens que… ») est conservée.");
        default:
          return out("error", "Action inconnue.");
      }
    }

    function handle(text) {
      var intent = parse(text);
      if (intent.name === "vide") return out("empty");
      push("user", String(text));
      var o = respond(intent);
      if (o.kind === "reply" || o.kind === "refused" || o.kind === "stop") push("bot", o.text);
      return o;
    }

    function respond(intent) {
      var p = intent.params, d, rows;
      switch (intent.name) {
        case "stop": return out("stop", "Lecture arrêtée.");
        case "aide":
          return out("reply", "Commandes disponibles :\n• heure, date\n• infos\n• retiens que mon anniversaire est le 10 décembre\n• que sais-tu sur anniversaire / mémoire\n• oublie anniversaire / oublie tout\n• efface la conversation\n• stop (arrête la lecture vocale)" + (opts.helpExtra ? "\n" + opts.helpExtra : ""));
        case "heure": d = now(); return out("reply", "Heure du téléphone : " + p2(d.getHours()) + ":" + p2(d.getMinutes()) + ":" + p2(d.getSeconds()) + ".");
        case "date": d = now(); return out("reply", "Nous sommes le " + JOURS[d.getDay()] + " " + d.getDate() + " " + MOIS[d.getMonth()] + " " + d.getFullYear() + ".");
        case "infos":
          if (opts.infos) return out("reply", typeof opts.infos === "function" ? opts.infos(store.persistent()) : String(opts.infos));
          return out("reply", "Sublime Mobile V" + VERSION + " — prototype local. Aucun modèle d'IA n'est intégré : je comprends des commandes par règles. " +
            (store.persistent() ? "Ta mémoire est enregistrée dans ce navigateur." : "Le stockage est indisponible : rien n'est conservé."));
        case "negation": return out("reply", "J'ai compris une négation, donc je ne fais rien. Reformule ta demande sans négation si tu veux que j'agisse.");
        case "rappel": return out("reply", "Les rappels ne sont pas encore disponibles dans cette version (prévus avec l'application Android native). Je peux en revanche mémoriser : « retiens que … ».");
        case "memoriser":
          if (looksSensitive(p.label + " " + p.value)) {
            return out("refused", "Je ne mémorise pas les mots de passe, codes ou numéros de carte : ce n'est pas assez sûr.");
          }
          return execute(intent);
        case "rappeler": return execute(intent);
        case "oublier":
          rows = findFacts(p.query);
          if (!rows.length) return out("reply", "Je n'ai rien mémorisé sous « " + p.query + " ».");
          if (rows.length > 1) return out("reply", "Plusieurs éléments correspondent, précise lequel :\n" + listLines(rows));
          intent.params.targetKey = rows[0].key; intent.params.targetLabel = rows[0].label;
          return out("confirm", "Oublier « " + rows[0].label + " : " + rows[0].value + " » ?", { intent: intent });
        case "oublier_tout":
          if (!facts.length) return out("reply", "La mémoire est déjà vide.");
          return out("confirm", "Oublier TOUTE la mémoire (" + facts.length + " élément(s)) ?", { intent: intent });
        case "effacer_conversation":
          return out("confirm", "Effacer toute la conversation ? (ta mémoire est conservée)", { intent: intent });
        default: {
          var msg = "Je ne comprends pas encore cette demande.";
          if (p.suggestion) msg += " Tu voulais peut-être dire « " + p.suggestion + " » ?";
          return out("reply", msg + "\nTape « aide » pour voir ce que je sais faire.");
        }
      }
    }

    function confirm(pending, accepted) {
      if (!pending || !pending.intent) return out("error", "Rien à confirmer.");
      if (!accepted) {
        var c = out("reply", "Action annulée.");
        push("bot", c.text);
        return out("cancelled", c.text);
      }
      var o = execute(pending.intent);
      if (o.kind === "reply") push("bot", o.text);
      return o;
    }

    return {
      handle: handle,
      confirm: confirm,
      getHistory: function () { return history.slice(); },
      getFacts: function () { return facts.map(function (f) { return Object.assign({}, f); }); },
      warnings: function () { return warnings.slice(); },
      persistent: function () { return store.persistent(); },
      clearConversation: function () { return execute(Intent("effacer_conversation")); },
      record: function (role, text) {
        if ((role === "user" || role === "bot") && typeof text === "string" && text) push(role, text);
      },
      welcome: function (msg) {
        if (!history.length) push("bot", msg || ("Bonjour. Je suis Sublime Mobile V" + VERSION + ". Tape « aide » pour découvrir mes commandes."));
      }
    };
  }

  return {
    VERSION: VERSION, fold: fold, normalize: normalize, parse: parse, keyOf: keyOf,
    looksSensitive: looksSensitive, createEngine: createEngine, SafeStorage: SafeStorage,
    HISTORY_KEY: HISTORY_KEY, FACTS_KEY: FACTS_KEY, APPS_HINT: APPS_HINT
  };
});
