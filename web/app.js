(function () {
  const bridge = window.TomateBridge;
  if (!bridge) return;

  const $ = (id) => document.getElementById(id);

  function loadInitial() {
    const state = JSON.parse(bridge.getFullState());
    renderService(state);
    renderTapSelectors(state);
    renderVoice(state);
    renderDetection(state);
  }

  function renderService(state) {
    const badge = $("statusBadge");
    badge.textContent = state.isRunning ? "Activo y escuchando" : "Detenido";
    badge.classList.toggle("active", !!state.isRunning);
    $("btnToggleService").textContent = state.isRunning ? "Detener Servicio" : "Activar Escucha";
    $("tvWebVersion").textContent = "Interfaz web v" + state.webVersion + " • APK " + state.appVersion;
    $("tvLogs").textContent = state.logs.length
      ? state.logs.join("\n")
      : "Sin eventos aún. Activa la escucha y presiona el botón de tus audífonos.";
  }

  function renderTapSelectors(state) {
    const actions = state.buttonActions;
    [1, 2, 3, 4].forEach((taps) => {
      const sel = $("tap" + taps);
      sel.innerHTML = "";
      actions.forEach((a) => {
        const opt = document.createElement("option");
        opt.value = a.id;
        opt.textContent = a.label;
        sel.appendChild(opt);
      });
      sel.value = state.tapActions[String(taps)] || "none";
      sel.onchange = () => bridge.setTapAction(taps, sel.value);
    });
  }

  function renderVoice(state) {
    $("etAssistantName").value = state.assistantName;
    $("etWeatherCity").value = state.weatherCity;
    $("swAlwaysListening").checked = !!state.alwaysListening;
    $("swSpeak").checked = !!state.speakResponses;
    renderCommands(state.commands);
  }

  function renderCommands(commands) {
    const box = $("commandList");
    box.innerHTML = "";
    if (!commands.length) {
      box.innerHTML = '<div class="muted">No hay comandos configurados.</div>';
      return;
    }
    commands.forEach((cmd) => {
      const btn = document.createElement("button");
      btn.className = "outline";
      btn.textContent = `"${cmd.phrase}" → ${cmd.description}`;
      btn.onclick = () => {
        if (confirm(`¿Eliminar "${cmd.phrase}"?`)) {
          bridge.removeVoiceCommand(cmd.id);
          loadInitial();
        }
      };
      box.appendChild(btn);
    });
  }

  function renderDetection(state) {
    $("sliderTapWindow").value = state.tapWindowMs;
    $("tvTapWindow").textContent = state.tapWindowMs + " ms";
    $("swVibrate").checked = !!state.vibrate;
    $("swKeepAlive").checked = !!state.keepAlive;
  }

  function openModal(title, builder) {
    $("modalTitle").textContent = title;
    const body = $("modalBody");
    body.innerHTML = "";
    builder(body, closeModal);
    $("modalBackdrop").classList.add("open");
  }

  function closeModal() {
    $("modalBackdrop").classList.remove("open");
  }

  $("modalCancel").onclick = closeModal;

  $("btnToggleService").onclick = () => bridge.toggleService();
  $("btnTestFlash").onclick = () => bridge.toggleTestFlash();
  $("btnSyncWeb").onclick = () => bridge.syncWebNow();
  $("btnClearLogs").onclick = () => bridge.clearLogs();
  $("btnTestVoice").onclick = () => bridge.testVoiceOnce();

  $("etAssistantName").oninput = (e) => bridge.setAssistantName(e.target.value);
  $("etWeatherCity").oninput = (e) => bridge.setWeatherCity(e.target.value);
  $("swAlwaysListening").onchange = (e) => bridge.setAlwaysListening(e.target.checked);
  $("swSpeak").onchange = (e) => bridge.setSpeakResponses(e.target.checked);

  $("sliderTapWindow").oninput = (e) => {
    $("tvTapWindow").textContent = e.target.value + " ms";
    bridge.setTapWindowMs(Number(e.target.value));
  };
  $("swVibrate").onchange = (e) => bridge.setVibrate(e.target.checked);
  $("swKeepAlive").onchange = (e) => bridge.setKeepAlive(e.target.checked);

  $("btnCreateCmd").onclick = () => {
    const actions = JSON.parse(bridge.getVoiceActions());
    openModal("1. Elige qué hará el comando", (body, close) => {
      actions.forEach((act) => {
        const item = document.createElement("div");
        item.className = "list-item";
        item.textContent = act.label;
        item.onclick = () => {
          close();
          if (act.id === "open_app") {
            pickApp();
          } else if (act.id === "call_phone" || act.id === "call_whatsapp" || act.id === "call_auto") {
            pickCallMode(act);
          } else {
            askPhrase(act.id, "", "", "", "");
          }
        };
        body.appendChild(item);
      });
    });
  };

  function pickApp() {
    const apps = JSON.parse(bridge.getInstalledApps());
    openModal("Elige la aplicación", (body, close) => {
      apps.forEach((app) => {
        const item = document.createElement("div");
        item.className = "list-item";
        item.textContent = app.name;
        item.onclick = () => {
          close();
          askPhrase("open_app", app.pkg, app.name, "", "");
        };
        body.appendChild(item);
      });
    });
  }

  function pickCallMode(act) {
    openModal("¿Cómo elegir el contacto?", (body, close) => {
      const dyn = document.createElement("div");
      dyn.className = "list-item";
      dyn.textContent = 'Por nombre hablado (ej. "llama a [nombre]")';
      dyn.onclick = () => {
        close();
        askPhrase(act.id, "", "", "", "");
      };
      body.appendChild(dyn);

      const fixed = document.createElement("div");
      fixed.className = "list-item";
      fixed.textContent = "Elegir un contacto fijo de la agenda";
      fixed.onclick = () => {
        close();
        pickContact(act);
      };
      body.appendChild(fixed);
    });
  }

  function pickContact(act) {
    const contacts = JSON.parse(bridge.getContacts());
    if (!contacts.length) {
      alert("No se encontraron contactos o falta permiso de contactos.");
      return;
    }
    openModal("Elige el contacto", (body, close) => {
      contacts.forEach((c) => {
        const item = document.createElement("div");
        item.className = "list-item";
        const tag = c.hasWhatsApp ? "WhatsApp ✓" : "Solo normal";
        item.textContent = `${c.name} (${c.phone}) • ${tag}`;
        item.onclick = () => {
          close();
          let finalAction = act.id;
          if (act.id === "call_whatsapp" && !c.hasWhatsApp) {
            if (confirm(`${c.name} aparece como "Solo normal". ¿Usar Llamada normal en su lugar?`)) {
              finalAction = "call_phone";
            }
          }
          askPhrase(finalAction, "", "", c.name, c.phone);
        };
        body.appendChild(item);
      });
    });
  }

  function askPhrase(actionId, pkg, appName, contactName, phone) {
    openModal("2. ¿Cómo se debe decir?", (body, close) => {
      const info = document.createElement("div");
      info.className = "muted";
      info.style.marginBottom = "8px";
      info.textContent = "Escribe solo el comando, SIN incluir el nombre del asistente.";
      body.appendChild(info);

      const inp = document.createElement("input");
      inp.type = "text";
      inp.placeholder = actionId === "open_app" ? `abre ${appName.toLowerCase()}` : "ej. qué hora es";
      body.appendChild(inp);

      const save = document.createElement("button");
      save.textContent = "Guardar comando";
      save.style.marginTop = "10px";
      save.style.width = "100%";
      save.onclick = () => {
        const phrase = inp.value.trim();
        if (!phrase) return;
        bridge.addVoiceCommand(actionId, phrase, pkg, appName, contactName, phone);
        close();
        loadInitial();
      };
      body.appendChild(save);
    });
  }

  window.onNativeStateChanged = () => {
    const state = JSON.parse(bridge.getFullState());
    renderService(state);
  };

  loadInitial();
})();
