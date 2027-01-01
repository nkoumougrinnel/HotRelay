// Actualise la page sans clignoter : on recharge le HTML et on remplace le contenu.
// Le HTML vient du serveur, déjà échappé : aucune donnée n'est insérée à la main ici.
(function () {
  var delay = Number(document.body.dataset.refresh || 0);
  if (!delay) return;
  function tick() {
    fetch(location.href, { headers: { "Accept": "text/html" }, cache: "no-store" })
      .then(function (r) {
        // Redirection (ex. : une session vient de démarrer) : on suit la nouvelle adresse
        if (r.redirected && r.url !== location.href) { location.href = r.url; return null; }
        return r.ok ? r.text() : null;
      })
      .then(function (html) {
        if (!html) { setTimeout(tick, delay * 2); return; }  // erreur : on réessaie plus tard
        var next = new DOMParser().parseFromString(html, "text/html");
        var page = document.querySelector(".page");
        var fresh = next.querySelector(".page");
        if (page && fresh) page.innerHTML = fresh.innerHTML;
        var d = Number(next.body.dataset.refresh || 0);
        if (d) setTimeout(tick, d);  // la session vient de finir : on arrête d'actualiser
      })
      .catch(function () { setTimeout(tick, delay * 2); });  // serveur coupé : on réessaie
  }
  setTimeout(tick, delay);
})();
