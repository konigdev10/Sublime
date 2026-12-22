"use strict";
// Test de l'interface avec un FAUX pont Android (SublimeNative). Ce n'est PAS le vrai Android.
const { chromium } = require("playwright");
const http = require("http"), fs = require("fs"), path = require("path");
const WEB = path.join(__dirname, "..", "app", "src", "main", "assets", "web");

function fake() {
  window.__calls = []; window.__stops = 0;
  const perms = { files: true, apps: true, reminders: true, calls: true, voice: true, folder: "" };
  window.SublimeNative = {
    stop() { window.__stops++; },
    call(id, action, json) {
      const p = JSON.parse(json);
      window.__calls.push({ action, p });
      let r;
      if (action === "perm.get") r = { ok: true, text: "perms", data: perms };
      else if (action === "perm.set") { perms[p.key] = p.value; r = { ok: true, text: "", data: perms }; }
      else if (action === "fs.pick") { perms.folder = "Sublime"; r = { ok: true, text: "Dossier de travail : « Sublime ».", data: perms }; }
      else if (action === "fs.organize" && p.dry) r = { ok: true, text: "Je vais ranger 3 fichier(s) :\n• Images : 3" };
      else if (action === "fs.organize") r = { ok: true, text: "Rangement terminé : 3 fichier(s) déplacé(s)." };
      else if (action === "fs.list") r = { ok: true, text: "« dossier de travail » — 1 élément(s) :\n• a.txt (1 Ko)" };
      else if (action === "fs.trash") r = { ok: true, text: "Mis à la corbeille : b.txt." };
      else if (action === "fs.read") r = { ok: false, text: "Introuvable : « x.txt »." };
      else if (action === "stt.listen") r = { ok: true, text: "liste mes fichiers" };
      else if (action === "tts.speak") { window.__spoken = (window.__spoken || []).concat([p.text]); r = { ok: true, text: "" }; }
      else r = { ok: true, text: "OK " + action };
      setTimeout(() => window.__sublimeResult(id, JSON.stringify(r)), 10);
    }
  };
}

const server = http.createServer((req, res) => {
  const f = path.join(WEB, req.url === "/" ? "index.html" : decodeURIComponent(req.url.split("?")[0]));
  if (!f.startsWith(WEB) || !fs.existsSync(f)) { res.writeHead(404); res.end(); return; }
  const t = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css" }[path.extname(f)] || "application/octet-stream";
  res.writeHead(200, { "content-type": t + "; charset=utf-8" }); res.end(fs.readFileSync(f));
});

const results = [];
function check(n, c, d) { results.push(!!c); console.log((c ? "PASS " : "FAIL ") + n + (c ? "" : "  -> " + JSON.stringify(d))); }

(async () => {
  await new Promise((r) => server.listen(0, r));
  const url = "http://127.0.0.1:" + server.address().port + "/";
  const browser = await chromium.launch();
  async function open(withNative) {
    const ctx = await browser.newContext({ viewport: { width: 360, height: 740 } });
    const page = await ctx.newPage();
    const errors = [];
    page.on("pageerror", (e) => errors.push(e.message));
    page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
    page.on("dialog", () => errors.push("confirm natif utilisé"));
    if (withNative) await page.addInitScript(fake);
    await page.goto(url);
    return { ctx, page, errors };
  }
  const say = async (p, t) => { await p.fill("#message", t); await p.press("#message", "Enter"); };
  const last = (p) => p.$$eval(".bubble", (n) => n[n.length - 1].textContent);
  const calls = (p) => p.evaluate(() => window.__calls.filter((c) => c.action !== "perm.get"));
  const settle = (p) => p.waitForFunction(() => document.getElementById("status").textContent === "" , null, { timeout: 3000 });

  {
    const { ctx, page, errors } = await open(true);
    await page.waitForTimeout(100);
    check("au démarrage, l'état des permissions est demandé à Android", (await page.evaluate(() => window.__calls[0].action)) === "perm.get");
    await say(page, "liste mes fichiers"); await settle(page); await page.waitForTimeout(60);
    check("« liste mes fichiers » → fs.list envoyé à Android, réponse affichée", (await last(page)).includes("a.txt"), await last(page));
    await say(page, "heure"); await page.waitForTimeout(50);
    check("commande locale (heure) : aucun appel à Android", (await calls(page)).length === 1);

    await say(page, "supprime b.txt");
    await page.waitForSelector("#confirm:not([hidden])");
    check("suppression : confirmation affichée AVANT d'appeler Android", (await calls(page)).length === 1);
    await page.click("#confirm-no"); await page.waitForTimeout(50);
    check("suppression refusée : rien n'est envoyé", (await calls(page)).length === 1 && (await last(page)) === "Action annulée.");
    await say(page, "supprime b.txt");
    await page.waitForSelector("#confirm:not([hidden])"); await page.click("#confirm-yes"); await page.waitForTimeout(80);
    const c = await calls(page);
    check("suppression confirmée : fs.trash envoyé", c[c.length - 1].action === "fs.trash" && c[c.length - 1].p.path === "b.txt", c);

    await say(page, "range mes fichiers par type");
    await page.waitForSelector("#confirm:not([hidden])");
    const txt = await page.textContent("#confirm-text");
    check("rangement : aperçu d'Android montré dans la confirmation", /ranger 3 fichier/.test(txt) && /Continuer/.test(txt), txt);
    await page.click("#confirm-yes"); await page.waitForTimeout(80);
    const c2 = await calls(page);
    check("rangement : d'abord dry:true, puis exécution réelle", c2.filter((x) => x.action === "fs.organize").map((x) => !!x.p.dry).join() === "true,false", c2);
    check("rangement : résultat final affiché", (await last(page)).includes("Rangement terminé"));

    await say(page, "lis x.txt"); await page.waitForTimeout(80);
    check("erreur Android affichée clairement", (await last(page)).startsWith("Impossible : Introuvable"), await last(page));

    await say(page, "écris dans notes.txt : mon mot de passe est 1234"); await page.waitForTimeout(60);
    check("mot de passe : jamais écrit dans un fichier", /mots de passe/.test(await last(page)) && !(await calls(page)).some((x) => x.action === "fs.write"));

    const trashBefore = (await calls(page)).filter((x) => x.action === "fs.trash").length;
    await say(page, "ne supprime pas b.txt"); await page.waitForTimeout(60);
    check("négation : rien n'est exécuté", (await calls(page)).filter((x) => x.action === "fs.trash").length === trashBefore && /négation/.test(await last(page)));

    await say(page, "supprime tout"); await page.waitForTimeout(60);
    check("« supprime tout » refusé sans appeler Android", /pas tout/.test(await last(page)));

    await say(page, "retiens que j'aime le rap"); await say(page, "que sais-tu sur rap");
    check("mémoire locale toujours fonctionnelle", (await last(page)).includes("rap"));

    await page.click("#stop");
    check("bouton Arrêt → Android.stop() appelé", (await page.evaluate(() => window.__stops)) >= 1);

    await page.click("#mic"); await page.waitForFunction(() => document.getElementById("message").value !== "");
    check("micro : le texte reconnu arrive dans le champ (sans envoi automatique)", (await page.inputValue("#message")) === "liste mes fichiers");
    await page.fill("#message", "");

    await page.click(".settings summary");
    await page.uncheck('[data-perm="files"]'); await page.waitForTimeout(60);
    const c3 = await calls(page);
    check("interrupteur de permission → perm.set envoyé", c3[c3.length - 1].action === "perm.set" && c3[c3.length - 1].p.key === "files" && c3[c3.length - 1].p.value === false, c3[c3.length - 1]);
    await page.click("#pick"); await page.waitForTimeout(80);
    check("bouton « dossier de travail » → fs.pick, nom affiché", (await page.textContent("#folder")).includes("Sublime"));

    await page.check("#autovoice"); await say(page, "heure"); await page.waitForTimeout(80);
    check("lecture automatique : la réponse est envoyée à la synthèse vocale Android", (await page.evaluate(() => (window.__spoken || []).length)) >= 1);
    check("aucune erreur JS ni confirm natif", errors.length === 0, errors);
    await ctx.close();
  }

  {
    const { ctx, page, errors } = await open(false);
    await say(page, "liste mes fichiers"); await page.waitForTimeout(80);
    check("hors de l'application Android : message honnête, pas de plantage", /application Android/.test(await last(page)), await last(page));
    await say(page, "aide"); await page.waitForTimeout(40);
    check("l'aide liste les nouvelles commandes", /renomme a\.txt en b\.txt/.test(await last(page)));
    check("sans pont : aucune erreur JS", errors.length === 0, errors);
    await page.setViewportSize({ width: 360, height: 740 });
    check("pas de débordement horizontal à 360 px", await page.evaluate(() => document.documentElement.scrollWidth <= 360));
    await ctx.close();
  }

  await browser.close(); server.close();
  const ok = results.filter(Boolean).length;
  console.log("\n" + ok + "/" + results.length + " vérifications réussies");
  process.exit(ok === results.length ? 0 : 1);
})().catch((e) => { console.error(e); process.exit(1); });
