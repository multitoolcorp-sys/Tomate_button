(function () {
  const bridge = window.TomateBridge;
  if (!bridge) return;

  const $ = (id) => document.getElementById(id);
  let lastState = null;
  let logFilter = "all";

  function applyTheme(mode) {
    if (mode === "light" || mode === "dark") {
      document.documentElement.setAttribute("data-theme", mode);
    } else {
      document.documentElement.removeAttribute("data-theme");
    }
  }

  function loadInitial() {
    lastState = JSON.parse(bridge.getFullState());
    applyTheme(lastState.themeMode);
    renderService(lastState);
    renderTapSelectors(lastState);
    renderVoice(lastState);
    renderSettings(lastState);
    renderLogs(lastState);
  }

  function renderService(state) {
    const badge = $("statusBadge");
    badge.textContent = state.isRunning ? "Activo y escuchando" : "Detenido";
    badge.classList.toggle("active", !!state.isRunning);
    $("btnToggleService").textContent = state.isRunning ? "Detener Servicio" : "Activar Escucha";
    $("tvWebVersion").textContent = "Interfaz web v" + state.webVersion + " • APK " + state.appVersion;
  }

  function renderLogs(state) {
    const q = ($("searchLogs").value || "").toLowerCase().trim();
    const filtered = (state.logs || []).filter((line) => {
      const low = line.toLowerCase();
      if (logFilter === "voz" && !low.includes("voz") && !low.includes("clima") && !low.includes("notificaci")) return false;
      if (logFilter === "toque" && !low.includes("toque") && !low.includes("tecla")) return false;
      if (logFilter === "error" && !low.includes("error") && !low.includes("falta") && !low.includes("bloque")) return false;
      if (q && !low.includes(q)) return false;
      return true;
    });
    $("tvLogs").textContent = filtered.length
      ? filtered.join("\n")
      : "Sin eventos que coincidan.";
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

    const micSel = $("selectMic");
    micSel.innerHTML = "";
    (state.microphones || []).forEach((m) => {
      const opt = document.createElement("option");
      opt.value = String(m.id);
      opt.textContent = m.label;
      micSel.appendChild(opt);
    });
    micSel.value = String(state.selectedMicId ?? -1);

    renderCommands(state.commands || []);
    renderNotes(state.notes || []);

    const mode = state.assistantMode || (state.geminiEnabled ? "gemini" : "local");
    renderVoiceMode(mode);
    $("etGeminiKey").value = state.geminiApiKey || "";
    renderGeminiModels(state);
  }

  function renderGeminiModels(state) {
    const sel = $("selectGeminiModel");
    sel.innerHTML = "";
    const models = state.geminiModels || [];
    if (!models.length) {
      const opt = document.createElement("option");
      opt.value = state.geminiModel || "gemini-2.5-flash";
      opt.textContent = (state.geminiModel || "gemini-2.5-flash") + " (pulsa Detectar modelos)";
      sel.appendChild(opt);
    } else {
      models.forEach((m) => {
        const opt = document.createElement("option");
        opt.value = m.id;
        opt.textContent = m.displayName || m.id;
        sel.appendChild(opt);
      });
    }
    sel.value = state.geminiModel || (models[0] ? models[0].id : "gemini-2.5-flash");
  }

  function renderVoiceMode(mode) {
    $("btnModeHybrid").classList.toggle("active", mode === "hybrid");
    $("btnModeLocal").classList.toggle("active", mode === "local");
    $("btnModeGemini").classList.toggle("active", mode === "gemini");
    const hints = {
      hybrid: "Activo: Híbrido (comandos locales primero; si no coincide, usa Gemini con control total).",
      local: "Activo: Solo Local sin IA (usa únicamente tus comandos configurados).",
      gemini: "Activo: Solo Gemini IA (todas tus órdenes van directo a Gemini con control total)."
    };
    $("tvVoiceModeHint").textContent = hints[mode] || hints.hybrid;
  }

  function renderCommands(commands) {
    const box = $("commandList");
    box.innerHTML = "";
    const q = ($("searchCommands").value || "").toLowerCase().trim();
    const list = commands.filter((c) => {
      if (!q) return true;
      return c.phrase.toLowerCase().includes(q) || c.description.toLowerCase().includes(q);
    });
    if (!list.length) {
      box.innerHTML = '<div class="muted">No hay comandos que coincidan.</div>';
      return;
    }
    list.forEach((cmd) => {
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

  function renderNotes(notes) {
    const box = $("notesList");
    box.innerHTML = "";
    if (!notes.length) {
      box.textContent = "No hay notas guardadas.";
      return;
    }
    notes.forEach((n, idx) => {
      const btn = document.createElement("button");
      btn.className = "outline";
      btn.textContent = `${idx + 1}. ${n}  (toca para borrar)`;
      btn.onclick = () => {
        bridge.removeNoteAt(idx);
        loadInitial();
      };
      box.appendChild(btn);
    });
  }

  function renderSettings(state) {
    $("sliderTapWindow").value = state.tapWindowMs;
    $("tvTapWindow").textContent = state.tapWindowMs + " ms";
    $("swVibrate").checked = !!state.vibrate;
    $("swKeepAlive").checked = !!state.keepAlive;
    $("swAutoHeadset").checked = !!state.autoStartHeadset;
    $("swAutoBoot").checked = !!state.autoStartBoot;
    $("selectTheme").value = state.themeMode || "auto";

    $("tvNotifStatus").textContent = state.notificationAccess
      ? `Acceso a notificaciones: Activo (${(state.activeNotifications || []).length} activas)`
      : "Acceso a notificaciones: No concedido";

    const preview = (state.activeNotifications || []).slice(0, 3)
      .map((n) => `• ${n.appName}: ${n.title || n.text}`)
      .join("\n");
    $("notifPreview").textContent = preview;
  }

  // Navegación por pestañas
  document.querySelectorAll(".nav-btn").forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll(".nav-btn").forEach((b) => b.classList.remove("active"));
      document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
      btn.classList.add("active");
      $("tab-" + btn.dataset.tab).classList.add("active");
    };
  });

  // Filtros de registro
  document.querySelectorAll("[data-log-filter]").forEach((chip) => {
    chip.onclick = () => {
      document.querySelectorAll("[data-log-filter]").forEach((c) => c.classList.remove("active"));
      chip.classList.add("active");
      logFilter = chip.dataset.logFilter;
      if (lastState) renderLogs(lastState);
    };
  });

  $("searchLogs").oninput = () => {
    if (lastState) renderLogs(lastState);
  };
  $("searchCommands").oninput = () => {
    if (lastState) renderCommands(lastState.commands || []);
  };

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
  $("btnNotifSettings").onclick = () => bridge.openNotificationAccessSettings();
  $("btnBatterySettings").onclick = () => bridge.openBatteryOptimizationSettings();

  $("etAssistantName").oninput = (e) => bridge.setAssistantName(e.target.value);
  $("etWeatherCity").oninput = (e) => bridge.setWeatherCity(e.target.value);
  $("selectMic").onchange = (e) => bridge.setSelectedMicId(Number(e.target.value));
  $("swAlwaysListening").onchange = (e) => bridge.setAlwaysListening(e.target.checked);
  $("swSpeak").onchange = (e) => bridge.setSpeakResponses(e.target.checked);
  function requireGeminiBridge() {
    if (typeof bridge.setGeminiEnabled !== "function" || typeof bridge.testGemini !== "function") {
      alert("Tu APK actual es anterior a Gemini IA. Descarga e instala el último APK desde GitHub Releases.");
      return false;
    }
    return true;
  }

  function setVoiceMode(mode) {
    if (!requireGeminiBridge()) return;
    if (typeof bridge.setAssistantMode === "function") {
      bridge.setAssistantMode(mode);
    } else {
      bridge.setGeminiEnabled(mode !== "local");
    }
    renderVoiceMode(mode);
  }

  $("btnModeHybrid").onclick = () => setVoiceMode("hybrid");
  $("btnModeLocal").onclick = () => setVoiceMode("local");
  $("btnModeGemini").onclick = () => setVoiceMode("gemini");
  $("etGeminiKey").oninput = (e) => {
    if (typeof bridge.setGeminiApiKey === "function") bridge.setGeminiApiKey(e.target.value);
  };
  $("selectGeminiModel").onchange = (e) => {
    if (typeof bridge.setGeminiModel === "function") bridge.setGeminiModel(e.target.value);
  };
  $("btnDetectModels").onclick = () => {
    if (!requireGeminiBridge() || typeof bridge.fetchGeminiModels !== "function") {
      alert("Instala el último APK para usar la detección automática de modelos.");
      return;
    }
    const key = ($("etGeminiKey").value || "").trim();
    if (!key) {
      $("tvGeminiStatus").textContent = "Pega primero tu Gemini API Key.";
      return;
    }
    bridge.setGeminiApiKey(key);
    $("tvGeminiStatus").textContent = "Consultando modelos disponibles en tu API...";
    bridge.fetchGeminiModels();
  };
  $("btnTestGemini").onclick = () => {
    if (!requireGeminiBridge()) return;
    const key = ($("etGeminiKey").value || "").trim();
    if (!key) {
      $("tvGeminiStatus").textContent = "Pega primero tu Gemini API Key.";
      return;
    }
    bridge.setGeminiApiKey(key);
    $("tvGeminiStatus").textContent = "Probando conexión con Gemini...";
    bridge.testGemini();
  };

  $("sliderTapWindow").oninput = (e) => {
    $("tvTapWindow").textContent = e.target.value + " ms";
    bridge.setTapWindowMs(Number(e.target.value));
  };
  $("swVibrate").onchange = (e) => bridge.setVibrate(e.target.checked);
  $("swKeepAlive").onchange = (e) => bridge.setKeepAlive(e.target.checked);
  $("swAutoHeadset").onchange = (e) => bridge.setAutoStartHeadset(e.target.checked);
  $("swAutoBoot").onchange = (e) => bridge.setAutoStartBoot(e.target.checked);
  $("selectTheme").onchange = (e) => {
    bridge.setThemeMode(e.target.value);
    applyTheme(e.target.value);
  };

  $("btnExport").onclick = () => {
    const json = bridge.exportConfigJson();
    openModal("Respaldo JSON (copia este texto)", (body) => {
      const ta = document.createElement("textarea");
      ta.rows = 10;
      ta.value = json;
      body.appendChild(ta);
    });
  };

  $("btnImport").onclick = () => {
    openModal("Importar respaldo JSON", (body, close) => {
      const ta = document.createElement("textarea");
      ta.rows = 8;
      ta.placeholder = "Pega aquí tu JSON exportado...";
      body.appendChild(ta);
      const btn = document.createElement("button");
      btn.textContent = "Importar ahora";
      btn.style.marginTop = "10px";
      btn.style.width = "100%";
      btn.onclick = () => {
        if (bridge.importConfigJson(ta.value)) {
          close();
          loadInitial();
          alert("Configuración importada.");
        } else {
          alert("JSON inválido.");
        }
      };
      body.appendChild(btn);
    });
  };

  $("btnCreateCmd").onclick = () => {
    const actions = JSON.parse(bridge.getVoiceActions());
    openModal("1. Elige qué hará el comando", (body, close) => {
      const search = document.createElement("input");
      search.type = "text";
      search.placeholder = "Buscar acción...";
      search.style.marginBottom = "8px";
      body.appendChild(search);

      const listBox = document.createElement("div");
      body.appendChild(listBox);

      function render(filter) {
        listBox.innerHTML = "";
        actions
          .filter((a) => !filter || a.label.toLowerCase().includes(filter))
          .forEach((act) => {
            const item = document.createElement("div");
            item.className = "list-item";
            item.textContent = act.label;
            item.onclick = () => {
              close();
              if (act.id === "open_app") {
                pickApp();
              } else if (
                act.id === "call_phone" ||
                act.id === "call_whatsapp" ||
                act.id === "call_auto" ||
                act.id === "whatsapp_message"
              ) {
                pickCallMode(act);
              } else {
                askPhrase(act.id, "", "", "", "");
              }
            };
            listBox.appendChild(item);
          });
      }

      search.oninput = () => render(search.value.toLowerCase().trim());
      render("");
    });
  };

  function pickApp() {
    const apps = JSON.parse(bridge.getInstalledApps());
    openModal("Elige la aplicación", (body, close) => {
      const search = document.createElement("input");
      search.type = "text";
      search.placeholder = "Buscar aplicación...";
      search.style.marginBottom = "8px";
      body.appendChild(search);

      const listBox = document.createElement("div");
      body.appendChild(listBox);

      function render(filter) {
        listBox.innerHTML = "";
        apps
          .filter((a) => !filter || a.name.toLowerCase().includes(filter))
          .forEach((app) => {
            const item = document.createElement("div");
            item.className = "list-item";
            item.textContent = app.name;
            item.onclick = () => {
              close();
              askPhrase("open_app", app.pkg, app.name, "", "");
            };
            listBox.appendChild(item);
          });
      }

      search.oninput = () => render(search.value.toLowerCase().trim());
      render("");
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
      const search = document.createElement("input");
      search.type = "text";
      search.placeholder = "Buscar por nombre o número...";
      search.style.marginBottom = "8px";
      body.appendChild(search);

      let waFilter = "all";
      const chips = document.createElement("div");
      chips.className = "chips";
      [
        ["all", "Todos"],
        ["wa", "WhatsApp ✓"],
        ["normal", "Solo normal"]
      ].forEach(([key, label]) => {
        const c = document.createElement("button");
        c.className = "chip" + (key === "all" ? " active" : "");
        c.textContent = label;
        c.onclick = () => {
          chips.querySelectorAll(".chip").forEach((x) => x.classList.remove("active"));
          c.classList.add("active");
          waFilter = key;
          render();
        };
        chips.appendChild(c);
      });
      body.appendChild(chips);

      const listBox = document.createElement("div");
      body.appendChild(listBox);

      function render() {
        const q = search.value.toLowerCase().trim();
        listBox.innerHTML = "";
        contacts
          .filter((c) => {
            if (waFilter === "wa" && !c.hasWhatsApp) return false;
            if (waFilter === "normal" && c.hasWhatsApp) return false;
            if (q && !c.name.toLowerCase().includes(q) && !c.phone.includes(q)) return false;
            return true;
          })
          .forEach((c) => {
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
            listBox.appendChild(item);
          });
      }

      search.oninput = render;
      render();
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
      const placeholders = {
        open_app: `abre ${appName.toLowerCase()}`,
        list_notifications: "lista notificaciones",
        read_notification: "lee notificacion",
        set_timer: "temporizador de",
        add_note: "anota",
        read_notes: "lee mis notas",
        volume_up: "sube el volumen",
        volume_down: "baja el volumen",
        volume_mute: "silencia"
      };
      inp.placeholder = placeholders[actionId] || "ej. qué hora es";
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
    lastState = JSON.parse(bridge.getFullState());
    renderService(lastState);
    renderLogs(lastState);
    renderSettings(lastState);
    renderGeminiModels(lastState);
    const geminiLog = (lastState.logs || []).find((l) => l.includes("Prueba Gemini"));
    if (geminiLog && $("tvGeminiStatus")) {
      $("tvGeminiStatus").textContent = geminiLog;
    }
  };

  loadInitial();
})();
