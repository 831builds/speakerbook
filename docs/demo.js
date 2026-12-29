// when the second sentence starts in each recording, in seconds
const second = { heart: 1.33, michael: 1.47, emma: 1.49, george: 1.62 };
const audio = document.getElementById("audio"), play = document.getElementById("play"), shape = document.getElementById("shape");
const lines = [...document.querySelectorAll("#text span")], voices = [...document.querySelectorAll("#voices button")];
let voice = "heart";
audio.src = "audio/heart.mp3";

function mark() {
  const on = !audio.paused && !audio.ended, now = audio.currentTime < second[voice] ? 0 : 1;
  lines.forEach((l, i) => l.classList.toggle("on", on && i === now));
  shape.setAttribute("d", on ? "M7 5h3.500v14H7zM13.500 5H17v14h-3.500z" : "M7 4.500v15l12.500-7.500z");
  play.setAttribute("aria-label", on ? "Pause" : "Play");
}
["play", "pause", "ended", "timeupdate"].forEach(e => audio.addEventListener(e, mark));
play.addEventListener("click", () => { audio.paused ? audio.play().catch(() => {}) : audio.pause(); });
voices.forEach(b => b.addEventListener("click", () => {
  voice = b.dataset.v;
  voices.forEach(v => v.setAttribute("aria-pressed", String(v === b)));
  audio.src = "audio/" + voice + ".mp3";
  audio.play().catch(() => {});
}));
