(() => {
  async function refresh() {
    const conn = document.getElementById("conn");
    const synced = document.getElementById("synced");
    if (!conn || !synced) {
      return;
    }
    try {
      const s = await (await fetch("/support/status.json", { cache: "no-store" })).json();
      conn.textContent = s.online ? "online" : "offline";
      const at = s.syncedAt ? new Date(s.syncedAt) : null;
      synced.textContent = at
        ? "synced " + at.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }) : "never synced";
    } catch (e) {}
  }
  refresh();
  setInterval(refresh, 10000);
})();
