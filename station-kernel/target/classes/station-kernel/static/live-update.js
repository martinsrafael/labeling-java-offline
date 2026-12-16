(() => {
  const POLL_MS = 2000;
  const QUIET_MS = 5000;
  const ACTIVITY_EVERY_MS = 1000;
  const CSRF_FIELD = "_csrf";
  const CSRF_HEADER = "X-CSRF-Token";

  const meta = document.querySelector('meta[name="module-version"]');
  const pageVersion = meta ? meta.content : null;
  let csrf = null;
  let lastInput = 0;
  let lastActivityPost = 0;
  let pendingRequests = 0;
  let reloading = false;

  function keepKey(form, index) {
    return "keep:" + location.pathname + ":" + (form.id || form.getAttribute("data-keep") || index);
  }

  function keptForms() {
    return Array.from(document.querySelectorAll("form[data-keep]"));
  }

  function keepable(el) {
    return el.name && el.name !== CSRF_FIELD && !["password", "file", "hidden", "submit", "button"].includes(el.type);
  }

  // A field joins storage only after its stored value was applied, so late htmx-loaded fields never blank it.
  const restored = new WeakSet();

  function stored(form, i) {
    try {
      return JSON.parse(sessionStorage.getItem(keepKey(form, i)) || "null");
    } catch (e) {
      return null;
    }
  }

  function saveForms() {
    keptForms().forEach((form, i) => {
      const values = stored(form, i) || {};
      const fields = Array.from(form.elements).filter(el => keepable(el) && restored.has(el));
      fields.filter(el => el.type === "checkbox" || el.type === "radio").forEach(el => delete values[el.name]);
      fields.forEach(el => {
        if (el.type === "checkbox" || el.type === "radio") {
          if (el.checked) {
            values[el.name] = el.type === "checkbox" ? true : el.value;
          }
        } else {
          values[el.name] = el.value;
        }
      });
      try {
        sessionStorage.setItem(keepKey(form, i), JSON.stringify(values));
      } catch (e) {}
    });
  }

  function apply(el, values) {
    if (!(el.name in values)) {
      if (el.type === "checkbox") {
        el.checked = false;
      }
      return;
    }
    const v = values[el.name];
    if (el.type === "checkbox") {
      el.checked = v === true;
    } else if (el.type === "radio") {
      el.checked = el.value === v;
    } else {
      el.value = v;
    }
    el.dispatchEvent(new Event("change", { bubbles: true }));
  }

  function restoreForms() {
    keptForms().forEach((form, i) => {
      const values = stored(form, i);
      Array.from(form.elements).filter(keepable).forEach(el => {
        if (values) {
          apply(el, values);
        }
        restored.add(el);
      });
    });
  }

  // Fields swapped in by htmx after load only get a stored value if they arrive empty.
  function restoreNewFields() {
    keptForms().forEach((form, i) => {
      const values = stored(form, i);
      Array.from(form.elements).filter(el => keepable(el) && !restored.has(el)).forEach(el => {
        const empty = el.type === "checkbox" || el.type === "radio" ? false : el.value === "";
        if (values && empty && el.name in values) {
          apply(el, values);
        }
        restored.add(el);
      });
    });
  }

  function onInput() {
    lastInput = Date.now();
    if (lastInput - lastActivityPost < ACTIVITY_EVERY_MS) {
      return;
    }
    lastActivityPost = lastInput;
    fetch("/kernel/activity", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ at: lastInput })
    }).catch(() => {});
  }

  async function poll() {
    try {
      const r = await fetch("/kernel/version", { cache: "no-store" });
      if (!r.ok) {
        return;
      }
      const data = await r.json();
      csrf = data.csrf || csrf;
      if (meta && data.module !== pageVersion) {
        maybeReload();
      }
    } catch (e) {}
  }

  // A print is an htmx POST from this page, so waiting for open requests also waits for the print.
  function maybeReload() {
    if (reloading || pendingRequests > 0 || Date.now() - lastInput < QUIET_MS) {
      return;
    }
    reloading = true;
    saveForms();
    location.reload();
  }

  function addCsrfField(form) {
    let field = form.querySelector('input[name="' + CSRF_FIELD + '"]');
    if (!field) {
      field = document.createElement("input");
      field.type = "hidden";
      field.name = CSRF_FIELD;
      form.appendChild(field);
    }
    field.value = csrf;
  }

  document.addEventListener("keydown", onInput, true);
  document.addEventListener("pointerdown", onInput, true);
  document.addEventListener("input", e => {
    if (e.target.form && e.target.form.hasAttribute("data-keep")) {
      saveForms();
    }
  }, true);
  document.addEventListener("change", e => {
    if (e.isTrusted && e.target.form && e.target.form.hasAttribute("data-keep")) {
      saveForms();
    }
  }, true);

  document.addEventListener("htmx:confirm", e => {
    if (csrf || (e.detail.verb || "get").toLowerCase() === "get") {
      return;
    }
    e.preventDefault();
    poll().then(() => e.detail.issueRequest(true));
  });
  document.addEventListener("htmx:configRequest", e => {
    if (csrf) {
      e.detail.headers[CSRF_HEADER] = csrf;
    }
  });
  document.addEventListener("htmx:beforeRequest", () => {
    pendingRequests++;
  });
  document.addEventListener("htmx:afterSettle", restoreNewFields);
  document.addEventListener("htmx:afterRequest", () => {
    pendingRequests = Math.max(0, pendingRequests - 1);
  });

  document.addEventListener("submit", e => {
    const form = e.target;
    if ((form.getAttribute("method") || "get").toLowerCase() !== "post" || form.hasAttribute("hx-post")) {
      return;
    }
    if (csrf) {
      addCsrfField(form);
      return;
    }
    e.preventDefault();
    poll().then(() => {
      if (csrf) {
        addCsrfField(form);
        form.submit();
      }
    });
  }, true);

  function init() {
    restoreForms();
    poll();
    setInterval(poll, POLL_MS);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})();
