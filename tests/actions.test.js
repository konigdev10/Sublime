"use strict";
const test = require("node:test");
const assert = require("node:assert");
const A = require("../app/src/main/assets/web/actions.js");
const NOW = new Date(2026, 11, 20, 21, 0, 0).getTime();
const P = (t) => A.parse(t, NOW);
const is = (t, action, params) => {
  const r = P(t);
  assert.ok(r && r.action === action, t + " => " + JSON.stringify(r));
  if (params) for (const k of Object.keys(params)) assert.deepStrictEqual(r.params[k], params[k], t + " / " + k);
  return r;
};

test("fichiers : liste, dossier, renommer, déplacer, copier", () => {
  is("liste mes fichiers", "fs.list", { path: "" });
  is("liste les fichiers dans Photos", "fs.list", { path: "Photos" });
  is("que contient le dossier Cours", "fs.list", { path: "Cours" });
  is("crée un dossier Cours", "fs.mkdir", { path: "Cours" });
  is("crée un dossier TP dans Cours", "fs.mkdir", { path: "Cours/TP" });
  is("renomme a.txt en b.txt", "fs.rename", { path: "a.txt", newName: "b.txt" });
  is("renomme « Mon Fichier.pdf » en Cours.pdf", "fs.rename", { path: "Mon Fichier.pdf", newName: "Cours.pdf" });
  is("déplace b.txt dans Cours", "fs.move", { path: "b.txt", dest: "Cours" });
  is("range b.txt dans Cours", "fs.move", { path: "b.txt", dest: "Cours" });
  is("copie b.txt dans Sauvegarde", "fs.copy", { path: "b.txt", dest: "Sauvegarde" });
  is("déplace rapport.pdf vers la racine", "fs.move", { dest: "" });
});

test("suppression : corbeille + confirmation, jamais tout d'un coup", () => {
  const r = is("supprime b.txt", "fs.trash", { path: "b.txt" });
  assert.ok(r.confirm && /corbeille/.test(r.confirm));
  assert.ok(P("supprime tout").say);
  assert.ok(P("supprime tous mes fichiers").say);
  assert.ok(P("supprime le dossier de travail").say);
  const v = is("vide la corbeille", "fs.emptyTrash");
  assert.ok(/DÉFINITIVEMENT/.test(v.confirm));
  is("restaure b.txt", "fs.restore", { name: "b.txt" });
});

test("lecture, écriture, remplacement : aperçu pour les modifications", () => {
  is("lis notes.txt", "fs.read", { path: "notes.txt" });
  is("écris dans notes.txt : une idée géniale", "fs.write", { path: "notes.txt", text: "une idée géniale", mode: "append" });
  is("crée un fichier notes.txt avec Bonjour tout le monde", "fs.write", { path: "notes.txt", text: "Bonjour tout le monde", mode: "create" });
  const r = is("remplace chat par chien dans notes.txt", "fs.replace", { path: "notes.txt", from: "chat", to: "chien" });
  assert.strictEqual(r.preview, true);
  { const q = P("lis photo.jpg"); assert.ok(!q || q.action !== "fs.read"); } // pas un fichier texte
});

test("recherche, rangement, renommage en série (aperçu obligatoire)", () => {
  is("cherche rapport", "fs.find", { query: "rapport" });
  is("cherche rapport dans Cours", "fs.find", { query: "rapport", path: "Cours" });
  assert.strictEqual(is("range mes fichiers par type", "fs.organize").preview, true);
  assert.strictEqual(is("range mes fichiers dans Photos", "fs.organize", { path: "Photos" }).preview, true);
  const b = is("renomme en série les .jpg avec le préfixe Vacances", "fs.batchRename", { ext: "jpg", prefix: "Vacances" });
  assert.strictEqual(b.preview, true);
  is("choisis le dossier de travail", "fs.pick");
  is("quel est mon dossier de travail", "fs.info");
});

test("téléphone : applis, réglages, lampe, minuteur, alarme, composeur", () => {
  is("ouvre WhatsApp", "app.open", { name: "WhatsApp" });
  is("lance l'application Chrome", "app.open", { name: "Chrome" });
  is("ouvre les réglages wifi", "settings.open", { which: "wifi" });
  is("ouvre les paramètres", "settings.open", { which: "general" });
  is("allume la lampe", "torch.set", { on: true });
  is("éteins la lampe", "torch.set", { on: false });
  is("minuteur 10 minutes", "timer.set", { seconds: 600 });
  is("mets un minuteur de 1h30", "timer.set", { seconds: 5400 });
  is("minuteur une demi heure", "timer.set", { seconds: 1800 });
  assert.ok(P("minuteur bientôt").say);
  is("réveille-moi à 6h30", "alarm.set", { hour: 6, minute: 30 });
  is("appelle 242 06 123 45 67", "dial", { number: "242061234567" });
  is("appelle maman", "contact.call", { name: "maman" });
  is("cherche contact Jean", "contact.find", { query: "Jean" });
  is("batterie", "battery.status");
  is("infos téléphone", "device.info");
  is("volume 60%", "volume.set", { mode: "set", level: 60 });
  is("monte le son", "volume.set", { mode: "up" });
  is("baisse le son", "volume.set", { mode: "down" });
  is("coupe le son", "volume.set", { mode: "mute" });
  is("luminosité 50%", "brightness.set", { level: 50 });
  is("mon agenda", "calendar.list");
  is("ajoute un événement Réunion demain à 10h", "calendar.add", { title: "Réunion" });
  is("partage Bonjour tout le monde", "share.text", { text: "Bonjour tout le monde" });
  is("ouvre https://google.com", "url.open", { url: "https://google.com" });
});

test("rappels : durée relative, heure absolue, demain", () => {
  let r = is("rappelle-moi dans 20 minutes de boire de l'eau", "reminder.add", { text: "boire de l'eau" });
  assert.strictEqual(r.params.atMs, NOW + 20 * 60000);
  r = is("rappelle-moi dans un quart d'heure de sortir le riz", "reminder.add", { text: "sortir le riz" });
  assert.strictEqual(r.params.atMs, NOW + 15 * 60000);
  r = is("rappelle-moi dans 2 heures de réviser", "reminder.add", { text: "réviser" });
  assert.strictEqual(r.params.atMs, NOW + 2 * 3600000);
  r = is("rappelle-moi à 22h d'appeler papa", "reminder.add", { text: "appeler papa" });
  assert.strictEqual(r.params.atMs, new Date(2026, 11, 20, 22, 0).getTime());
  r = is("rappelle-moi à 8h de courir", "reminder.add", { text: "courir" });
  assert.strictEqual(r.params.atMs, new Date(2026, 11, 21, 8, 0).getTime()); // heure passée aujourd'hui → demain
  r = is("rappelle-moi demain à 8h30 de réviser", "reminder.add", { text: "réviser" });
  assert.strictEqual(r.params.atMs, new Date(2026, 11, 21, 8, 30).getTime());
  r = is("rappelle-moi ce soir à 10h de manger", "reminder.add");
  assert.strictEqual(r.params.atMs, new Date(2026, 11, 20, 22, 0).getTime());
  assert.ok(P("rappelle-moi ce soir à 9h de manger").say); // 21h = déjà passé
  assert.ok(P("rappelle-moi de manger").say); // pas d'heure : on demande
  is("mes rappels", "reminder.list");
  assert.ok(is("annule mes rappels", "reminder.cancelAll").confirm);
});

test("sécurité et suivi", () => {
  is("journal", "journal.get");
  is("permissions", "perm.get");
});

test("ce qui n'est pas une action retourne null", () => {
  for (const t of ["bonjour", "quelle est la capitale du Congo", "raconte-moi une blague", "retiens que j'aime le rap", ""]) {
    assert.strictEqual(P(t), null, t);
  }
});

test("parseDuration", () => {
  assert.strictEqual(A.parseDuration("10 minutes"), 600);
  assert.strictEqual(A.parseDuration("1h30"), 5400);
  assert.strictEqual(A.parseDuration("1 heure et demie"), 5400);
  assert.strictEqual(A.parseDuration("45 secondes"), 45);
  assert.strictEqual(A.parseDuration("n'importe quoi"), null);
});
