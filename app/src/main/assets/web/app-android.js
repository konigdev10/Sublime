/* Sublime Android — interface. La logique de compréhension est dans core.js et actions.js ;
 * l'exécution (et les règles de sécurité) sont dans le code Android, via window.SublimeNative. */
(function () {
  "use strict";
  var core = window.SublimeCore, Actions = window.SublimeActions;
  var $ = function (id) { return document.getElementById(id); };
  var chat = $("chat"), form = $("form"), input = $("message"), banner = $("banner"), statusEl = $("status");
  var micBtn = $("mic"), voiceBtn = $("voice"), stopBtn = $("stop");

  var storage = null;
  try { storage = window.localStorage; } catch (e) { storage = null; }
  var engine = core.createEngine({
    storage: storage,
    helpExtra: Actions.HELP,
    infos: function (persistent) {
      return "Sublime Android V2.0 — assistant local. Il comprend des commandes par règles (ce n'est pas un modèle d'IA). " +
        "Aucune connexion Internet n'est utilisée. " +
        (persistent ? "Ta mémoire est enregistrée sur ce téléphone." : "Le stockage est indisponible : rien n'est conservé.");
    }
  });
  var lastReply = "", busy = false;
  var aiState = { enabled: false, hasKey: false, model: "google/gemini-2.5-flash" };

  /* ---------- pont Android ---------- */
  var pending = {}, seq = 0;
  window.__sublimeResult = function (id, json) {
    var cb = pending[id];
    if (!cb) return;
    delete pending[id];
    var r;
    try { r = JSON.parse(json); } catch (e) { r = { ok: false, text: "Réponse illisible d'Android." }; }
    cb(r);
  };
  function nativeCall(action, params) {
    return new Promise(function (resolve) {
      var N = window.SublimeNative;
      if (!N || typeof N.call !== "function") {
        resolve({ ok: false, text: "Cette action n'existe que dans l'application Android Sublime." });
        return;
      }
      var id = "c" + (++seq);
      pending[id] = resolve;
      try { N.call(id, action, JSON.stringify(params || {})); }
      catch (e) { delete pending[id]; resolve({ ok: false, text: "Erreur de communication avec Android." }); }
    });
  }

  /* ---------- affichage ---------- */
  function bubble(text, who) {
    var d = document.createElement("div");
    d.className = "bubble " + who;
    d.textContent = text; // jamais innerHTML
    chat.appendChild(d);
    if (d.scrollIntoView) d.scrollIntoView({ block: "end" });
  }
  function renderAll() {
    chat.textContent = "";
    var h = engine.getHistory();
    h.forEach(function (x) { bubble(x.text, x.role === "user" ? "user" : "bot"); });
    for (var i = h.length - 1; i >= 0; i--) { if (h[i].role === "bot") { lastReply = h[i].text; break; } }
  }
  function setStatus(t) { statusEl.textContent = t || ""; }
  function showBanner() {
    var w = engine.warnings();
    banner.textContent = w.join(" ");
    banner.hidden = w.length === 0;
  }
  function setBusy(b) {
    busy = b;
    setStatus(b ? "En cours… (le bouton Arrêt interrompt)" : "");
  }

  /* ---------- confirmation intégrée ---------- */
  var dlg = $("confirm"), dlgText = $("confirm-text"), yesBtn = $("confirm-yes"), noBtn = $("confirm-no");
  function askConfirm(text) {
    return new Promise(function (resolve) {
      var before = document.activeElement;
      function done(v) {
        dlg.hidden = true;
        yesBtn.removeEventListener("click", onYes);
        noBtn.removeEventListener("click", onNo);
        document.removeEventListener("keydown", onKey);
        if (before && before.focus) before.focus();
        resolve(v);
      }
      function onYes() { done(true); }
      function onNo() { done(false); }
      function onKey(e) { if (e.key === "Escape") done(false); }
      dlgText.textContent = text;
      dlg.hidden = false;
      yesBtn.addEventListener("click", onYes);
      noBtn.addEventListener("click", onNo);
      document.addEventListener("keydown", onKey);
      noBtn.focus();
    });
  }

  /* ---------- voix ---------- */
  var autoVoice = false;
  try { autoVoice = storage && storage.getItem("sublime_autovoice") === "1"; } catch (e) { autoVoice = false; }
  function speak(text) {
    if (!text) return;
    nativeCall("tts.speak", { text: text }).then(function (r) { if (!r.ok) setStatus(r.text); });
  }
  function maybeSpeak(text) { if (autoVoice && text) speak(text); }

  /* ---------- exécution d'une action ---------- */
  var WRITE_ACTIONS = { "fs.write": 1, "fs.replace": 1 };

  async function runAction(text, a) {
    engine.record("user", text);
    renderAll();
    if (a.say) { engine.record("bot", a.say); renderAll(); return; }
    if (WRITE_ACTIONS[a.action] && core.looksSensitive(text)) {
      engine.record("bot", "Je n'écris pas les mots de passe, codes ou numéros de carte dans des fichiers : ce n'est pas assez sûr.");
      renderAll();
      return;
    }
    var params = Object.assign({}, a.params);
    var confirmText = a.confirm || null;
    if (a.preview) {
      setBusy(true);
      var pv = await nativeCall(a.action, Object.assign({}, params, { dry: true }));
      setBusy(false);
      if (!pv.ok) { engine.record("bot", "Impossible : " + pv.text); renderAll(); return; }
      confirmText = pv.text + "\n\nContinuer ?";
    }
    if (confirmText) {
      renderAll();
      var ok = await askConfirm(confirmText);
      if (!ok) { engine.record("bot", "Action annulée."); renderAll(); return; }
    }
    setBusy(true);
    var r = await nativeCall(a.action, params);
    setBusy(false);
    var msg = r.ok ? (r.text || "C'est fait.") : "Impossible : " + r.text;
    engine.record("bot", msg);
    renderAll();
    if (a.action === "fs.pick" || a.action === "perm.set") refreshPerms(r.data);
    if (r.ok) maybeSpeak(msg);
  }

  async function runLocal(text) {
    var o = engine.handle(text);
    if (o.kind === "empty") return;
    if (o.kind === "stop") {
      if (window.SublimeNative && window.SublimeNative.stop) { try { window.SublimeNative.stop(); } catch (e) { /* rien */ } }
      setBusy(false);
    }
    if (o.kind === "confirm") {
      renderAll();
      var ok = await askConfirm(o.text);
      o = engine.confirm(o.pending, ok);
    }
    renderAll();
    if (o.text) { lastReply = o.text; if (o.kind === "reply") maybeSpeak(o.text); }
  }

  async function runAi(text) {
    var history = engine.getHistory().slice(-12);
    engine.record("user", text);
    renderAll();
    setBusy(true);
    setStatus("Sublime réfléchit… (Arrêt pour interrompre)");
    var r = await nativeCall("ai.ask", { message: text, history: history });
    setBusy(false);
    var msg = r.ok ? (r.text || "Réponse vide.") : ("Impossible : " + r.text);
    engine.record("bot", msg);
    renderAll();
    lastReply = msg;
    if (r.ok) maybeSpeak(msg);
  }

  async function submit(text) {
    text = String(text || "").trim();
    if (!text) return;
    if (busy) { setStatus("Une action est en cours. Appuie sur Arrêt pour l'interrompre."); return; }
    var intent = core.parse(text);
    var a = null;
    if (intent.name === "inconnu" || intent.name === "rappel") a = Actions.parse(text, Date.now());
    if (a) {
      await runAction(text, a);
    } else if (intent.name === "inconnu" && aiState.enabled && aiState.hasKey) {
      await runAi(text);
    } else {
      await runLocal(text);
    }
  }

  form.addEventListener("submit", function (e) {
    e.preventDefault();
    var t = input.value;
    input.value = "";
    submit(t);
  });
  Array.prototype.forEach.call(document.querySelectorAll("[data-say]"), function (b) {
    b.addEventListener("click", function () { submit(b.getAttribute("data-say")); });
  });
  stopBtn.addEventListener("click", function () {
    if (window.SublimeNative && window.SublimeNative.stop) { try { window.SublimeNative.stop(); } catch (e) { /* rien */ } }
    setBusy(false);
    setStatus("Arrêt demandé.");
  });
  $("clear").addEventListener("click", async function () {
    if (await askConfirm("Effacer toute la conversation ? (ta mémoire est conservée)")) {
      engine.clearConversation();
      renderAll();
    }
  });
  voiceBtn.addEventListener("click", function () {
    if (lastReply) speak(lastReply); else setStatus("Rien à lire pour l'instant.");
  });
  micBtn.addEventListener("click", async function () {
    var r = await nativeCall("stt.listen", {});
    if (r.ok) { input.value = r.text; input.focus(); setStatus("Vérifie le texte, puis appuie sur Envoyer."); }
    else setStatus(r.text);
  });

  /* ---------- réglages ---------- */
  var settingsView = $("settings-view"), openSettingsBtn = $("open-settings"), closeSettingsBtn = $("close-settings");
  function openSettings() {
    if (!settingsView) return;
    settingsView.hidden = false;
    if (closeSettingsBtn) closeSettingsBtn.focus();
  }
  function closeSettings() {
    if (!settingsView || settingsView.hidden) return;
    settingsView.hidden = true;
    if (openSettingsBtn) openSettingsBtn.focus();
  }
  if (openSettingsBtn) openSettingsBtn.addEventListener("click", openSettings);
  if (closeSettingsBtn) closeSettingsBtn.addEventListener("click", closeSettings);
  if (settingsView) {
    settingsView.addEventListener("click", function (e) { if (e.target === settingsView) closeSettings(); });
    document.addEventListener("keydown", function (e) { if (e.key === "Escape" && !settingsView.hidden && dlg.hidden) closeSettings(); });
  }
  var permBoxes = Array.prototype.slice.call(document.querySelectorAll("[data-perm]"));
  var aiEnabledBox = $("ai-enabled"), aiKeyInput = $("ai-key"), aiModelInput = $("ai-model");
  var aiKeyStatus = $("ai-key-status"), aiStatusEl = $("ai-status"), aiClearKeyBtn = $("ai-clear-key"), modeBadge = $("mode-badge");
  function refreshPerms(data) {
    if (!data) return;
    permBoxes.forEach(function (b) { var k = b.getAttribute("data-perm"); if (k in data) b.checked = !!data[k]; });
    $("folder").textContent = data.folder ? "Dossier : " + data.folder : "Aucun dossier choisi";
    if ("aiEnabled" in data) aiState.enabled = !!data.aiEnabled;
    if ("aiHasKey" in data) aiState.hasKey = !!data.aiHasKey;
    if ("aiModel" in data && data.aiModel) aiState.model = data.aiModel;
    if (aiEnabledBox) aiEnabledBox.checked = aiState.enabled;
    if (aiModelInput && aiState.model) aiModelInput.value = aiState.model;
    if (aiKeyStatus) aiKeyStatus.textContent = aiState.hasKey ? "Clé API enregistrée (masquée par sécurité)" : "Aucune clé enregistrée";
    if (aiClearKeyBtn) aiClearKeyBtn.hidden = !aiState.hasKey;
    if (modeBadge) {
      var active = aiState.enabled && aiState.hasKey;
      modeBadge.textContent = active ? "IA active" : "Hors ligne";
      modeBadge.classList.toggle("ai-on", active);
    }
  }
  var aiSaveBtn = $("ai-save");
  if (aiSaveBtn) {
    aiSaveBtn.addEventListener("click", async function () {
      var payload = {
        enabled: aiEnabledBox ? !!aiEnabledBox.checked : false,
        model: aiModelInput ? aiModelInput.value.trim() : "google/gemini-2.5-flash"
      };
      var typedKey = aiKeyInput ? aiKeyInput.value.trim() : "";
      if (typedKey) payload.apiKey = typedKey;
      var r = await nativeCall("ai.config", payload);
      if (aiKeyInput && typedKey && r.ok) aiKeyInput.value = "";
      if (r.data) refreshPerms(r.data);
      if (aiStatusEl) aiStatusEl.textContent = r.ok ? r.text : ("Impossible : " + r.text);
    });
  }
  if (aiClearKeyBtn) {
    aiClearKeyBtn.addEventListener("click", async function () {
      var r = await nativeCall("ai.config", { clearKey: true });
      if (r.data) refreshPerms(r.data);
      if (aiStatusEl) aiStatusEl.textContent = r.ok ? "Clé API supprimée." : ("Impossible : " + r.text);
    });
  }
  permBoxes.forEach(function (b) {
    b.addEventListener("change", function () {
      nativeCall("perm.set", { key: b.getAttribute("data-perm"), value: b.checked }).then(function (r) { refreshPerms(r.data); });
    });
  });
  $("pick").addEventListener("click", function () { submit("choisis le dossier de travail"); });
  var allFilesBtn = $("all-files");
  if (allFilesBtn) {
    allFilesBtn.addEventListener("click", async function () {
      var r = await nativeCall("perm.allFiles", {});
      setStatus(r.ok ? r.text : ("Impossible : " + r.text));
    });
  }
  var av = $("autovoice");
  av.checked = autoVoice;
  av.addEventListener("change", function () {
    autoVoice = av.checked;
    try { if (storage) storage.setItem("sublime_autovoice", autoVoice ? "1" : "0"); } catch (e) { /* rien */ }
  });

  engine.welcome("Bonjour, je suis Sublime. Je tourne entièrement sur ton téléphone, sans Internet. Commence par choisir ton dossier de travail (Réglages), puis tape « aide » pour voir ce que je sais faire.");
  renderAll();
  showBanner();
  nativeCall("perm.get", {}).then(function (r) { if (r.ok) refreshPerms(r.data); });
})();
