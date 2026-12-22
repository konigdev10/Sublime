/* Sublime Android — compréhension des commandes d'action (fichiers, applis, rappels…).
 * Aucune dépendance au DOM : testable sous Node. Ce module ne fait RIEN lui-même :
 * il transforme une phrase en une demande structurée {action, params, confirm?, preview?}.
 * L'exécution réelle (et le contrôle des permissions) est faite par le code Android.
 */
(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory(require("./core.js"));
  else root.SublimeActions = factory(root.SublimeCore);
})(typeof self !== "undefined" ? self : this, function (core) {
  "use strict";

  var fold = core.fold;
  var TRASH = ".Sublime_corbeille";

  var HELP =
    "Fichiers (dans ton dossier de travail) :\n" +
    "• liste mes fichiers / liste les fichiers dans Photos\n" +
    "• crée un dossier Cours / crée un fichier notes.txt avec Bonjour\n" +
    "• renomme a.txt en b.txt\n" +
    "• déplace b.txt dans Cours / copie b.txt dans Sauvegarde\n" +
    "• supprime b.txt (va à la corbeille) / restaure b.txt / vide la corbeille\n" +
    "• lis notes.txt / écris dans notes.txt : une idée\n" +
    "• remplace chat par chien dans notes.txt\n" +
    "• cherche rapport / range mes fichiers par type\n" +
    "• renomme en série les .jpg avec le préfixe Vacances\n" +
    "• choisis le dossier de travail / quel est mon dossier de travail\n" +
    "Téléphone :\n" +
    "• ouvre WhatsApp / ouvre les réglages wifi / ouvre https://google.com\n" +
    "• batterie / infos téléphone (stockage libre, version Android)\n" +
    "• volume 60% / monte le son / baisse le son / coupe le son\n" +
    "• luminosité 50% / luminosité max\n" +
    "• minuteur 10 minutes / réveille-moi à 6h30\n" +
    "• rappelle-moi dans 20 minutes de boire de l'eau / rappelle-moi demain à 8h de réviser\n" +
    "• mes rappels / annule mes rappels\n" +
    "• mon agenda / mes événements / ajoute un événement Réunion demain à 10h\n" +
    "• cherche contact Jean / appelle maman / appelle 242 06 123 45 67\n" +
    "• partage Bonjour tout le monde\n" +
    "• allume la lampe / éteins la lampe\n" +
    "Sécurité :\n" +
    "• journal (liste de mes dernières actions) / permissions\n" +
    "• stop (arrêt immédiat)";

  /* ---------- outils de texte ---------- */

  function prep(text) {
    var raw = String(text == null ? "" : text).normalize("NFC").trim();
    var f = fold(raw);
    var m = f.match(/^sublime[\s,:]+/);
    if (m) { raw = raw.slice(m[0].length); f = f.slice(m[0].length); }
    var prev;
    do {
      prev = f;
      m = f.match(/[\s,]+(?:s il te plait|s il vous plait|stp|svp|merci|please)\s*[.!?]*$/);
      if (m) { f = f.slice(0, m.index); raw = raw.slice(0, m.index); }
      m = f.match(/[\s.!?]+$/);
      if (m) { f = f.slice(0, m.index); raw = raw.slice(0, m.index); }
    } while (f !== prev);
    return { raw: raw, f: f };
  }

  function clean(s) {
    s = String(s == null ? "" : s).trim();
    var pairs = [["«", "»"], ["\"", "\""], ["“", "”"], ["'", "'"], ["‘", "’"]];
    for (var i = 0; i < pairs.length; i++) {
      if (s.length >= 2 && s.charAt(0) === pairs[i][0] && s.charAt(s.length - 1) === pairs[i][1]) {
        s = s.slice(1, -1).trim();
        break;
      }
    }
    return s.replace(/^[\s,:;]+|[\s,;]+$/g, "");
  }

  // Dossier désigné par l'utilisateur → chemin relatif ("" = racine du dossier de travail).
  function pathOf(s) {
    s = String(s == null ? "" : s).trim();
    var quoted = /^[«"“'‘]/.test(s);
    s = clean(s);
    if (!quoted) s = s.replace(/^(?:(?:le|la|l'|l’|mon|ma)\s*)?dossier\s+/i, "");
    var f = fold(s).replace(/^(?:le |la |l |mon |ma )+/, "");
    if (/^(?:ici|racine|la racine|dossier de travail|le dossier de travail|mon dossier de travail|tout|principal)$/.test(f)) return "";
    return s.replace(/\\/g, "/").replace(/^\/+|\/+$/g, "");
  }

  function slice(p, m, group) {
    // Récupère, dans le texte d'origine, la partie qui correspond au groupe `group`
    // (fold garde la longueur : mêmes positions). Un seul groupe suffixe est supposé.
    return p.raw.slice(m.index + m[0].length - (m[group] || "").length, m.index + m[0].length);
  }

  var EXT = "[a-z0-9]{1,5}";
  var TEXT_EXT = /\.(?:txt|md|csv|json|log|xml|html?|js|py|java|kt|ini|cfg|conf|ya?ml|tex|srt)$/;

  /* ---------- durées et heures ---------- */

  var NUMW = { un: 1, une: 1, deux: 2, trois: 3, quatre: 4, cinq: 5, six: 6, sept: 7, huit: 8, neuf: 9, dix: 10, quinze: 15, vingt: 20, trente: 30, quarante: 40, cinquante: 50 };
  var DUR_RE = /(\d+|un|une|deux|trois|quatre|cinq|six|sept|huit|neuf|dix|quinze|vingt|trente|quarante|cinquante)\s*(heures?|h|minutes?|mins?|mn|secondes?|secs?|s)\b/g;

  function parseDuration(f) {
    var total = 0, found = false, m, hadHours = false;
    var hm = f.match(/\b(\d+)\s*h\s*(\d{1,2})\b/);
    if (hm) {
      total += parseInt(hm[1], 10) * 3600 + parseInt(hm[2], 10) * 60;
      found = true; hadHours = true;
      f = f.replace(hm[0], " ");
    }
    DUR_RE.lastIndex = 0;
    while ((m = DUR_RE.exec(f)) !== null) {
      var n = /^\d+$/.test(m[1]) ? parseInt(m[1], 10) : NUMW[m[1]];
      var u = m[2].charAt(0);
      if (u === "h") { total += n * 3600; hadHours = true; }
      else if (u === "m") total += n * 60;
      else total += n;
      found = true;
    }
    if (/\bquart d heure\b/.test(f)) { total += 900; found = true; }
    else if (/\bdemi heure\b/.test(f)) { total += 1800; found = true; }
    else if (hadHours && /\bet demie?\b/.test(f)) total += 1800;
    return found && total > 0 ? total : null;
  }

  function fmtDuration(sec) {
    var h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60, out = [];
    if (h) out.push(h + " h");
    if (m) out.push(m + " min");
    if (s) out.push(s + " s");
    return out.join(" ");
  }

  function two(n) { return (n < 10 ? "0" : "") + n; }
  function fmtWhen(ms) {
    var d = new Date(ms);
    return two(d.getDate()) + "/" + two(d.getMonth() + 1) + " à " + two(d.getHours()) + "h" + two(d.getMinutes());
  }

  var TIME_RE = /(?:(demain|apres demain|ce soir|ce matin|cet apres midi|aujourd hui)\s+)?(?:a|vers)\s+(?:(midi|minuit)|(\d{1,2})\s*(?:h|:|heures?)\s*(\d{2})?)(?!\d)/;

  // Renvoie {ms} ou {error}.
  function absoluteTime(now, dayWord, h, m) {
    var d = new Date(now);
    d.setSeconds(0, 0);
    if (h > 23 || m > 59) return { error: "Heure invalide." };
    if ((dayWord === "ce soir" || dayWord === "cet apres midi") && h < 12) h += 12;
    d.setHours(h, m, 0, 0);
    if (dayWord === "demain") d.setDate(d.getDate() + 1);
    else if (dayWord === "apres demain") d.setDate(d.getDate() + 2);
    if (d.getTime() <= now) {
      if (!dayWord) d.setDate(d.getDate() + 1);
      else return { error: "Cette heure est déjà passée." };
    }
    return { ms: d.getTime() };
  }

  function parseReminder(p, restF, restRaw, now) {
    var when = null, cut = null, m;
    // relatif : « dans 10 minutes »
    m = restF.match(/\bdans\s+(.+?)(?=\s+(?:de|(?<!quart )d|pour|que|qu|afin)\s|$)/);
    if (m) {
      var sec = parseDuration(m[1]);
      if (sec) { when = now + sec * 1000; cut = m; }
    }
    // absolu : « demain à 8h », « à 18h30 »
    if (!when) {
      m = restF.match(TIME_RE);
      if (m) {
        var h = m[2] === "midi" ? 12 : m[2] === "minuit" ? 0 : parseInt(m[3], 10);
        var mi = m[4] ? parseInt(m[4], 10) : 0;
        var t = absoluteTime(now, m[1], h, mi);
        if (t.error) return { say: t.error };
        when = t.ms; cut = m;
      }
    }
    // jour seul : « demain », « ce soir »
    if (!when) {
      m = restF.match(/\b(demain|apres demain|ce soir)\b/);
      if (m) {
        var def = { "demain": 9, "apres demain": 9, "ce soir": 19 }[m[1]];
        var t2 = absoluteTime(now, m[1], def, 0);
        if (t2.error) return { say: t2.error };
        when = t2.ms; cut = m;
      }
    }
    if (!when) return { say: "Dis-moi quand : « rappelle-moi dans 10 minutes de … » ou « rappelle-moi demain à 8h de … »." };
    if (when - now > 366 * 86400000) return { say: "Je ne programme pas de rappel à plus d'un an." };
    if (when - now < 5000) when = now + 5000;
    var what = (restRaw.slice(0, cut.index) + " " + restRaw.slice(cut.index + cut[0].length)).replace(/\s+/g, " ");
    var prev;
    do {
      prev = what;
      what = what.replace(/^[\s,:;]+/, "").replace(/^(?:de|d['’ ]|que|qu['’ ]|pour|afin de)\s*/i, "").replace(/[\s,:;]+$/, "").replace(/\s+(?:de|d|que|pour)$/i, "");
    } while (what !== prev);
    what = what.slice(0, 120) || "Rappel de Sublime";
    return {
      action: "reminder.add",
      params: { atMs: when, text: what },
      label: "Rappel « " + what + " » le " + fmtWhen(when)
    };
  }

  var SETTINGS = [
    [/wifi|wi fi/, "wifi", "Wi-Fi"],
    [/bluetooth/, "bluetooth", "Bluetooth"],
    [/batterie|economie d energie/, "batterie", "Batterie"],
    [/son|volume|audio/, "son", "Son"],
    [/affichage|luminosite|ecran/, "affichage", "Affichage"],
    [/reseau|donnees|mobile|internet/, "reseau", "Réseau"],
    [/stockage|memoire/, "stockage", "Stockage"],
    [/applications?|applis?/, "applications", "Applications"]
  ];

  /* ---------- analyse ---------- */

  function parse(text, nowMs) {
    var now = typeof nowMs === "number" ? nowMs : Date.now();
    var p = prep(text), f = p.f, m, a, b, path;
    if (!f) return null;

    /* --- sécurité / suivi --- */
    if (/^(?:journal|mon journal|historique des actions|affiche le journal|montre le journal|montre moi le journal)$/.test(f)) {
      return { action: "journal.get", params: { n: 10 }, label: "Journal" };
    }
    if (/^(?:permissions?|autorisations?|mes permissions|mes autorisations)$/.test(f)) {
      return { action: "perm.get", params: {}, label: "Permissions" };
    }

    /* --- dossier de travail --- */
    if (/^(?:choisis|choisir|change|changer|definis|definir|selectionne|selectionner|configure|configurer)(?: le| mon)? dossier de travail$/.test(f)) {
      return { action: "fs.pick", params: {}, label: "Choix du dossier de travail" };
    }
    if (/^(?:quel est )?(?:mon |le )?dossier de travail(?: actuel)?$/.test(f)) {
      return { action: "fs.info", params: {}, label: "Dossier de travail" };
    }

    /* --- corbeille --- */
    if (/^(?:vide|vider|nettoie|nettoyer)(?: moi)? (?:la )?corbeille$/.test(f)) {
      return { action: "fs.emptyTrash", params: {}, label: "Vider la corbeille",
        confirm: "Vider la corbeille ? Les éléments seront supprimés DÉFINITIVEMENT." };
    }
    if (/^(?:liste|affiche|montre|voir)(?: moi)? (?:le contenu de )?la corbeille$/.test(f) || /^que contient la corbeille$/.test(f)) {
      return { action: "fs.list", params: { path: TRASH }, label: "Contenu de la corbeille" };
    }
    m = f.match(/^(?:restaure|restaurer|recupere|recuperer)(?: le| la| l)?(?: fichier| dossier)? (.+?)(?: de la corbeille)?$/);
    if (m) {
      a = clean(p.raw.slice(m.index + (m[0].indexOf(m[1])), m.index + m[0].indexOf(m[1]) + m[1].length));
      return { action: "fs.restore", params: { name: a }, label: "Restaurer " + a };
    }

    /* --- rangement et renommage en série --- */
    var dirTail = "", fo = f, ro = p.raw;
    m = f.match(/\s+(?:dans|du|de) (?:le |la )?(?:dossier )?(.+)$/);
    if (m && /^(?:range|ranger|trie|trier|organise|organiser|renomme|renommer)\b/.test(f)) {
      dirTail = pathOf(p.raw.slice(m.index + m[0].length - m[1].length));
      fo = f.slice(0, m.index); ro = p.raw.slice(0, m.index);
    }
    if (/^(?:range|ranger|trie|trier|organise|organiser)(?: moi)?(?: tout| tous)?(?: mes| les| le| ce)?(?: fichiers| documents| dossier| contenu)?(?: par type| par categorie| par extension)?$/.test(fo)) {
      return { action: "fs.organize", params: { path: dirTail }, preview: true, label: "Ranger par type" };
    }
    m = fo.match(new RegExp("^renomme(?:r)? en serie (?:tous )?(?:les )?(?:fichiers |photos |images )?\\.?(" + EXT + ") (?:avec|en|par) (?:le )?(?:prefixe |nom )(.+)$"));
    if (m) {
      var pref = clean(ro.slice(fo.length - m[2].length));
      return { action: "fs.batchRename", params: { path: dirTail, ext: m[1], prefix: pref }, preview: true,
        label: "Renommer en série les ." + m[1] + " en " + pref + "_001…" };
    }

    /* --- fichiers : lecture / écriture --- */
    m = f.match(new RegExp("^(?:ecris|ajoute|rajoute)(?: moi)?(?: le texte)? (?:dans|a|au) (?:le |la )?(?:fichier |note )?(\\S+\\." + EXT + ")\\s*(?::\\s*|\\s+)(.+)$"));
    if (m) {
      var fn = clean(p.raw.slice(f.indexOf(m[1], 4), f.indexOf(m[1], 4) + m[1].length));
      var txt = clean(p.raw.slice(p.raw.length - m[2].length));
      return { action: "fs.write", params: { path: pathOf(fn), text: txt, mode: "append" }, label: "Écrire dans " + fn };
    }
    m = f.match(new RegExp("^(?:cree|creer|fais|genere)(?: moi)? (?:un |le )?(?:nouveau )?(?:fichier|note) (?:nomme |appele )?(\\S+?)(?:\\s+(?:avec|contenant)\\s+(?:le texte |le contenu |:)?\\s*(.+))?$"));
    if (m) {
      var nm = clean(p.raw.slice(f.indexOf(m[1], 6), f.indexOf(m[1], 6) + m[1].length));
      var body = m[2] ? clean(p.raw.slice(p.raw.length - m[2].length)) : "";
      return { action: "fs.write", params: { path: pathOf(nm), text: body, mode: "create" }, label: "Créer le fichier " + nm };
    }
    m = f.match(new RegExp("^(?:remplace|remplacer|change|changer)(?: le texte)? (.+?) par (.+?) dans (?:le |la )?(?:fichier )?(\\S+\\." + EXT + ")$"));
    if (m) {
      var fileEnd = p.raw.length, fileStart = fileEnd - m[3].length;
      var rest = p.raw.slice(0, fileStart);
      var restF = f.slice(0, fileStart);
      var dansIdx = restF.lastIndexOf(" dans ");
      var mid = rest.slice(0, dansIdx);
      var midF = restF.slice(0, dansIdx);
      var parIdx = midF.indexOf(" par ");
      var head = midF.match(/^(?:remplace|remplacer|change|changer)(?: le texte)? /);
      var from = clean(mid.slice(head[0].length, parIdx));
      var to = clean(mid.slice(parIdx + 5));
      if (from) {
        return { action: "fs.replace", params: { path: pathOf(p.raw.slice(fileStart)), from: from, to: to }, preview: true,
          label: "Remplacer « " + from + " » par « " + to + " » dans " + p.raw.slice(fileStart) };
      }
    }
    m = f.match(new RegExp("^(?:lis|lire|affiche|montre|ouvre)(?: moi)? (?:le |la )?(?:contenu (?:du |de la |de l |de )?)?(?:fichier |note )?(\\S.*\\." + EXT + ")$"));
    if (m && TEXT_EXT.test(m[1])) {
      var rf = clean(p.raw.slice(p.raw.length - m[1].length));
      return { action: "fs.read", params: { path: pathOf(rf) }, label: "Lire " + rf };
    }

    /* --- fichiers : liste, dossier, renommer, déplacer, copier, supprimer, chercher --- */
    m = f.match(/^(?:liste|affiche|montre|voir)(?: moi)? (?:le )?contenu (?:du |de la |de l |de |d )(?:dossier )?(.+)$/) ||
        f.match(/^que contient (?:le dossier )?(.+)$/) ||
        f.match(/^ls (.+)$/);
    if (m) {
      path = pathOf(p.raw.slice(p.raw.length - m[1].length));
      return { action: "fs.list", params: { path: path }, label: "Liste de " + (path || "la racine") };
    }
    m = f.match(/^(?:liste|affiche|montre|voir)(?: moi)? (?:mes |les |tous mes |tous les )?(?:fichiers|documents|dossiers)(?: (?:du dossier|dans le dossier|dans|du|de) (.+))?$/) ||
        f.match(/^ls$/);
    if (m) {
      path = m[1] ? pathOf(p.raw.slice(p.raw.length - m[1].length)) : "";
      return { action: "fs.list", params: { path: path }, label: "Liste de " + (path || "la racine") };
    }
    m = f.match(/^(?:cree|creer|fais|ajoute|nouveau)(?: moi)? (?:un |le )?(?:nouveau )?dossier (?:nomme |appele |qui s appelle )?(.+?)(?: (?:dans|sous) (?:le dossier |le |la )?(.+))?$/);
    if (m) {
      var dn = m[1];
      var dnStart = f.indexOf(dn, 6);
      var name = clean(p.raw.slice(dnStart, dnStart + dn.length));
      var parent = m[2] ? pathOf(p.raw.slice(p.raw.length - m[2].length)) : "";
      return { action: "fs.mkdir", params: { path: parent ? parent + "/" + name : name }, label: "Créer le dossier " + name };
    }
    m = f.match(/^(?:renomme|renommer|change le nom de)(?: le| la| l| les)?(?: fichier| dossier)? (.+?) (?:en|par|comme|vers) (.+)$/);
    if (m) {
      var oldPart = m[1];
      var oStart = f.indexOf(oldPart, 6);
      var oldName = clean(p.raw.slice(oStart, oStart + oldPart.length));
      var newName = clean(p.raw.slice(p.raw.length - m[2].length));
      return { action: "fs.rename", params: { path: pathOf(oldName), newName: newName }, label: "Renommer " + oldName + " en " + newName };
    }
    m = f.match(/^(?:deplace|deplacer|bouge|mets|met|range|ranger)(?: le| la| l| les)?(?: fichier| dossier)? (.+?) (?:dans|vers|sur) (?:le dossier |le |la )?(.+)$/);
    if (m) {
      var sPart = m[1], sStart = f.indexOf(sPart, 2);
      var srcName = clean(p.raw.slice(sStart, sStart + sPart.length));
      var dest = pathOf(p.raw.slice(p.raw.length - m[2].length));
      return { action: "fs.move", params: { path: pathOf(srcName), dest: dest }, label: "Déplacer " + srcName + " vers " + (dest || "la racine") };
    }
    m = f.match(/^(?:copie|copier|duplique|dupliquer)(?: le| la| l| les)?(?: fichier| dossier)? (.+?) (?:dans|vers|sur) (?:le dossier |le |la )?(.+)$/);
    if (m) {
      var cPart = m[1], cStart = f.indexOf(cPart, 4);
      var cName = clean(p.raw.slice(cStart, cStart + cPart.length));
      var cDest = pathOf(p.raw.slice(p.raw.length - m[2].length));
      return { action: "fs.copy", params: { path: pathOf(cName), dest: cDest }, label: "Copier " + cName + " vers " + (cDest || "la racine") };
    }
    m = f.match(/^(?:supprime|supprimer|efface|effacer|jette|jeter|enleve|enlever)(?: le| la| l| les)?(?: fichier| dossier)? (.+)$/);
    if (m) {
      var tPart = m[1], tStart = f.length - tPart.length;
      var tName = clean(p.raw.slice(tStart));
      if (/^(?:tout|tous|toute|toutes)\b|\b(?:racine|dossier de travail)\b|^ici$/.test(f.replace(/^\S+\s+/, "").replace(/^(?:le |la |l |mon |ma |mes |les )+/, ""))) {
        return { say: "Je ne supprime pas tout un dossier de travail d'un coup. Dis-moi le nom précis du fichier ou du dossier." };
      }
      return { action: "fs.trash", params: { path: pathOf(tName) },
        confirm: "Mettre « " + tName + " » à la corbeille ? (tu pourras le récupérer avec « restaure " + tName + " »)",
        label: "Corbeille : " + tName };
    }
    m = f.match(/^(?:cherche|trouve|recherche)(?: le| un)? contact (.+)$/) || f.match(/^(?:quel est le )?numero de (.+)$/);
    if (m) {
      var cQuery = clean(p.raw.slice(f.length - m[1].length));
      return { action: "contact.find", params: { query: cQuery }, label: "Contact : " + cQuery };
    }
    m = f.match(/^(?:cherche|trouve|recherche|retrouve)(?: moi)? (?:le |la |les |mon |ma |mes )?(?:fichiers? |dossiers? |documents? )?(.+?)(?: dans (?:le dossier |le |la )?(.+))?$/);
    if (m && !/^(?:sur |dans |en memoire)/.test(m[1])) {
      var qStart = f.indexOf(m[1], 4);
      var q = clean(p.raw.slice(qStart, qStart + m[1].length));
      var qPath = m[2] ? pathOf(p.raw.slice(p.raw.length - m[2].length)) : "";
      return { action: "fs.find", params: { query: q, path: qPath }, label: "Chercher « " + q + " »" };
    }

    /* --- téléphone --- */
    if (/^(?:batterie|niveau de (?:la )?batterie|quel est (?:le )?niveau de (?:la )?batterie|etat de (?:la )?batterie|combien de batterie)$/.test(f)) {
      return { action: "battery.status", params: {}, label: "État de la batterie" };
    }
    if (/^(?:infos?(?: du| de mon)? telephone|informations?(?: du| de mon)? telephone|etat du telephone|mon telephone|espace de stockage|stockage libre|stockage|quel est mon stockage)$/.test(f)) {
      return { action: "device.info", params: {}, label: "Infos téléphone" };
    }
    if (/^(?:quel est le )?volume(?: actuel)?$/.test(f)) {
      return { action: "volume.get", params: { stream: "media" }, label: "Volume actuel" };
    }
    m = f.match(/^(?:monte|augmente)(?: un peu)? (?:le )?(?:son|volume)(?: (?:de la |du )?(sonnerie|alarme|notification|media))?$/);
    if (m) return { action: "volume.set", params: { mode: "up", stream: m[1] || "media" }, label: "Monter le volume" };
    m = f.match(/^(?:baisse|diminue)(?: un peu)? (?:le )?(?:son|volume)(?: (?:de la |du )?(sonnerie|alarme|notification|media))?$/);
    if (m) return { action: "volume.set", params: { mode: "down", stream: m[1] || "media" }, label: "Baisser le volume" };
    if (/^(?:coupe|eteins|muet)(?: le)? (?:son|volume)$/.test(f) || /^(?:mode )?silencieux$/.test(f)) {
      return { action: "volume.set", params: { mode: "mute", stream: "media" }, label: "Couper le son" };
    }
    m = f.match(/^(?:(?:mets|met|regle)(?: moi)? (?:le )?)?(?:volume|son)(?: (?:de la |du )?(sonnerie|alarme|notification|media))?(?: a| sur)? (\d{1,3})\s*%?$/);
    if (m) {
      return { action: "volume.set", params: { mode: "set", level: Math.min(100, parseInt(m[2], 10)), stream: m[1] || "media" }, label: "Volume " + m[2] + " %" };
    }
    if (/^(?:(?:mets|met|regle)(?: la)? )?luminosite (?:au )?max(?:imum)?$/.test(f)) {
      return { action: "brightness.set", params: { level: 100 }, label: "Luminosité 100 %" };
    }
    if (/^(?:(?:mets|met|regle)(?: la)? )?luminosite (?:au )?min(?:imum)?$/.test(f)) {
      return { action: "brightness.set", params: { level: 10 }, label: "Luminosité 10 %" };
    }
    m = f.match(/^(?:(?:mets|met|regle)(?: la)? )?luminosite(?: a| sur)? (\d{1,3})\s*%?$/);
    if (m) {
      return { action: "brightness.set", params: { level: Math.max(1, Math.min(100, parseInt(m[1], 10))) }, label: "Luminosité " + m[1] + " %" };
    }
    if (/^(?:mon agenda|agenda|mon calendrier|calendrier|mes evenements|liste (?:mes |les )?evenements|prochains evenements)$/.test(f)) {
      return { action: "calendar.list", params: {}, label: "Calendrier" };
    }
    m = f.match(/^(?:ajoute|cree|planifie)(?: un)? evenement (.+)$/);
    if (m) {
      var evStart = f.length - m[1].length;
      var evRaw = p.raw.slice(evStart);
      var evTime = parseReminder(p, m[1], evRaw, now);
      if (evTime && evTime.action === "reminder.add") {
        return { action: "calendar.add", params: { title: evTime.params.text, atMs: evTime.params.atMs }, label: "Événement : " + evTime.params.text };
      }
      return { action: "calendar.add", params: { title: clean(evRaw), atMs: now + 3600000 }, label: "Événement : " + clean(evRaw) };
    }
    m = f.match(/^(?:partage|envoyer en partage)(?: le texte)? (.+)$/);
    if (m) {
      var shTxt = clean(p.raw.slice(f.length - m[1].length));
      return { action: "share.text", params: { text: shTxt }, label: "Partager un texte" };
    }
    m = f.match(/^(?:ouvre|va sur|affiche) (https?:\/\/\S+)$/);
    if (m) {
      var url = clean(p.raw.slice(f.length - m[1].length));
      return { action: "url.open", params: { url: url }, label: "Ouvrir " + url };
    }

    m = f.match(/^(?:ouvre|ouvrir|va dans|affiche)(?: les| le| la)? (?:reglages|parametres|settings|options)(?: (?:du |de la |de l |de |d |des )?(.*))?$/);
    if (m) {
      var what = m[1] || "";
      var key = "general", nameFr = "Paramètres";
      for (var i = 0; i < SETTINGS.length; i++) {
        if (SETTINGS[i][0].test(what)) { key = SETTINGS[i][1]; nameFr = SETTINGS[i][2]; break; }
      }
      return { action: "settings.open", params: { which: key }, label: "Réglages : " + nameFr };
    }
    m = f.match(/^(?:allume|allumer|active|activer|mets|met)(?: moi)?(?: la| ma)? (?:lampe torche|lampe|torche|flash|lumiere)$/);
    if (m) return { action: "torch.set", params: { on: true }, label: "Allumer la lampe" };
    m = f.match(/^(?:eteins|eteindre|coupe|couper|desactive|desactiver|arrete|arreter)(?: la| ma)? (?:lampe torche|lampe|torche|flash|lumiere)$/);
    if (m) return { action: "torch.set", params: { on: false }, label: "Éteindre la lampe" };

    m = f.match(/^(?:(?:mets|met|lance|lancer|programme|regle|demarre|demarrer)(?: moi)? )?(?:un |le )?(?:minuteur|chrono|timer|compte a rebours)(?: de| pour| sur)? (.+)$/);
    if (m) {
      var sec2 = parseDuration(m[1]);
      if (!sec2) return { say: "Je n'ai pas compris la durée. Exemple : « minuteur 10 minutes »." };
      if (sec2 > 86400) return { say: "Le minuteur est limité à 24 heures." };
      return { action: "timer.set", params: { seconds: sec2 }, label: "Minuteur " + fmtDuration(sec2) };
    }
    m = f.match(/^(?:reveille moi|(?:mets|met|programme|regle) (?:moi )?(?:un |mon )?(?:reveil|alarme))(?: pour| a| vers)? (.+)$/);
    if (m) {
      var tm = (" a " + m[1]).match(/\ba\s+(?:(midi|minuit)|(\d{1,2})\s*(?:h|:|heures?)\s*(\d{2})?)(?!\d)/) || m[1].match(/^()(\d{1,2})\s*(?:h|:|heures?)\s*(\d{2})?(?!\d)/);
      if (!tm) return { say: "Je n'ai pas compris l'heure. Exemple : « réveille-moi à 6h30 »." };
      var hh = tm[1] === "midi" ? 12 : tm[1] === "minuit" ? 0 : parseInt(tm[2], 10);
      var mm = tm[3] ? parseInt(tm[3], 10) : 0;
      if (hh > 23 || mm > 59) return { say: "Heure invalide." };
      return { action: "alarm.set", params: { hour: hh, minute: mm }, label: "Alarme " + two(hh) + "h" + two(mm) };
    }

    if (/^(?:mes rappels|liste (?:mes |les )?rappels|montre (?:moi )?(?:mes |les )?rappels|quels sont mes rappels)$/.test(f)) {
      return { action: "reminder.list", params: {}, label: "Mes rappels" };
    }
    if (/^(?:annule|annuler|supprime|supprimer|efface|effacer)(?: tous)?(?: mes| les)? rappels$/.test(f)) {
      return { action: "reminder.cancelAll", params: {}, label: "Annuler les rappels", confirm: "Annuler TOUS tes rappels programmés ?" };
    }
    m = f.match(/^(?:rappelle moi|rappelle|previens moi|reveille moi)\s+(.+)$/);
    if (m) {
      var restStart = f.length - m[1].length;
      return parseReminder(p, m[1], p.raw.slice(restStart), now);
    }

    m = f.match(/^(?:appelle|appeler|compose|composer|telephone a|telephoner a)(?: le| au| moi)? ?(?:numero )?(\+?\d[\d ]{3,}\d)$/);
    if (m) {
      var digits = m[1].replace(/\s+/g, "");
      return { action: "dial", params: { number: digits }, label: "Composer " + digits };
    }
    m = f.match(/^(?:appelle|appeler|telephone a|telephoner a)\s+(.+)$/);
    if (m) {
      var contactName = clean(p.raw.slice(f.length - m[1].length));
      return { action: "contact.call", params: { name: contactName }, label: "Appeler " + contactName };
    }

    m = f.match(/^(?:ouvre|ouvrir|lance|lancer|demarre|demarrer)(?: moi)?(?: l application| l appli| l app| l| le| la| les)? (.+)$/);
    if (m) {
      var aStart = f.length - m[1].length;
      var appName = clean(p.raw.slice(aStart));
      return { action: "app.open", params: { name: appName }, label: "Ouvrir " + appName };
    }

    return null;
  }

  return { parse: parse, parseDuration: parseDuration, HELP: HELP, TRASH: TRASH, prep: prep, clean: clean, pathOf: pathOf };
});
