// WebView ancienne (avant 2020) : certains téléphones ne la mettent plus à jour.
// Les replis de mise en page sont à la fin d'app.css.

if (!Element.prototype.replaceChildren) {
  Element.prototype.replaceChildren = function (...children) {
    while (this.lastChild) this.lastChild.remove();
    this.append(...children);
  };
}
