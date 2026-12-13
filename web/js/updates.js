// updates.js — what Settings → Updates says for each answer from GET /api/updates (Docker one-click updates, D152).
// Kept apart from the page so it can be tested without a browser.

export const UPDATE_BUSY = ["checking", "downloading", "installing", "restarting"];

export function updateStep(s, startVersion) {
  // What the card shows for one answer from GET /api/updates (null = the server didn't answer: it is restarting).
  if (!s) return { busy: true, text: "Restarting Ratchet Wrench with the new version…" };
  if (s.state === "done" || (s.version && startVersion && s.version !== startVersion && s.version === s.new_version))
    return { busy: false, done: true, text: `Updated to version ${s.version}. Reloading…` };
  if (UPDATE_BUSY.includes(s.state)) return { busy: true, text: s.message || "Updating…" };
  if (s.state === "up_to_date") return { busy: false, text: s.message || "You have the latest version." };
  if (s.state === "error") return { busy: false, error: true, text: s.message || "The update didn't finish." };
  return { busy: false, text: "" };
}
