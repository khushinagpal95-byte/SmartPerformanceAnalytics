// Smart Performance Analytics - behaviour shared by every page (home page and dashboard):
//   1. the hamburger button that opens and closes the menu on small screens
//   2. highlighting the menu link of the page that is open

(function () {
  const toggle = document.getElementById('nav-toggle');
  const nav = document.getElementById('site-nav');

  function setMenu(open) {
    nav.classList.toggle('open', open);
    toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
    toggle.setAttribute('aria-label', open ? 'Close menu' : 'Open menu');
  }

  toggle.addEventListener('click', () => setMenu(!nav.classList.contains('open')));

  // choosing a link closes the menu (needed on the dashboard, where a link only changes the #part of the address)
  nav.addEventListener('click', (event) => {
    if (event.target.closest('a')) setMenu(false);
  });

  // Escape closes the menu; so does clicking anywhere outside it
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') setMenu(false);
  });
  document.addEventListener('click', (event) => {
    if (!event.target.closest('.site-header')) setMenu(false);
  });

  // when the window becomes wide enough for the full menu, reset the hamburger state
  window.matchMedia('(min-width: 1101px)').addEventListener('change', () => setMenu(false));

  // marks one menu link as the current page (used by both site pages; the dashboard calls it again when you switch sections)
  window.setActiveNav = function (key) {
    nav.querySelectorAll('a').forEach((link) => {
      const isActive = link.dataset.nav === key;
      link.classList.toggle('active', isActive);
      if (isActive) link.setAttribute('aria-current', 'page');
      else link.removeAttribute('aria-current');
    });
  };

  if (document.body.dataset.nav) window.setActiveNav(document.body.dataset.nav);
})();
