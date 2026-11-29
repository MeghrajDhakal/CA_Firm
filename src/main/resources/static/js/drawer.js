/**
 * Top-Layer Navigation Drawer, Theme Appearance Override & Legal Dialog Controller
 * Implements native <dialog> swipeable scroll-snap drawer, 3-state color-scheme switcher,
 * and progressive top-layer exit transitions.
 */
(function () {
  'use strict';

  function initSwipeDrawer() {
    const drawer = document.getElementById('executiveSlideDrawer');
    const openBtn = document.getElementById('openSlideMenuBtn');
    const closeBtn = document.getElementById('closeSlideMenuBtn');
    if (!drawer || !openBtn) return;

    const scroller = drawer.querySelector('.Drawer-scroller');
    const sheet = drawer.querySelector('.Drawer-sheet');
    if (!scroller || !sheet) return;

    async function openDrawer() {
      if (drawer.open) return;
      drawer.showModal();

      if (!CSS.supports('scroll-initial-target', 'nearest')) {
        scroller.scrollTo({ left: scroller.offsetWidth, behavior: 'instant' });
        await new Promise((resolve) =>
          requestAnimationFrame(() => requestAnimationFrame(resolve))
        );
      }

      scroller.scrollTo({ left: 0, behavior: 'auto' });
    }

    function closeDrawer() {
      if (!drawer.open) return;
      scroller.scrollTo({ left: scroller.offsetWidth, behavior: 'auto' });
    }

    if (!CSS.supports('animation-timeline: scroll()')) {
      scroller.addEventListener(
        'scroll',
        () => {
          const width = Math.max(sheet.offsetWidth, 1);
          const ratio = Math.max(0, Math.min(1, 1 - scroller.scrollLeft / width));
          drawer.style.setProperty('--drawer-backdrop', String(ratio));
        },
        { passive: true }
      );
    }

    const visibleThreshold = Math.min(0.05, 1 / Math.max(window.innerWidth, 1));
    const observer = new IntersectionObserver(
      (entries) => {
        const entry = entries.at(-1);
        if (!entry) return;

        if (entry.intersectionRatio < visibleThreshold && drawer.open) {
          drawer.close();
          openBtn.setAttribute('aria-expanded', 'false');
        } else if (entry.intersectionRatio >= 0.99 && drawer.open) {
          openBtn.setAttribute('aria-expanded', 'true');
        }
      },
      { root: drawer, threshold: [visibleThreshold, 0.99] }
    );
    observer.observe(sheet);

    openBtn.addEventListener('click', openDrawer);
    if (closeBtn) closeBtn.addEventListener('click', closeDrawer);

    drawer.addEventListener('click', (event) => {
      if (!sheet.contains(event.target)) {
        closeDrawer();
      }
    });

    drawer.addEventListener('cancel', (event) => {
      if (event.cancelable) {
        event.preventDefault();
        closeDrawer();
      }
    });

    drawer.addEventListener('close', () => {
      openBtn.setAttribute('aria-expanded', 'false');
    });

    drawer.querySelectorAll('a[href]').forEach((link) => {
      link.addEventListener('click', () => {
        closeDrawer();
      });
    });

    window.openDrawer = openDrawer;
    window.closeDrawer = closeDrawer;
  }

  function initThemeSwitcher() {
    const meta = document.querySelector('meta[name="color-scheme"]');
    const buttons = document.querySelectorAll('[data-theme-choice]');
    const systemLabel = document.getElementById('themeSystemLabel');
    if (!meta || !buttons.length) return;

    const mediaQuery = window.matchMedia('(prefers-color-scheme: dark)');

    function updateSystemLabel() {
      if (!systemLabel) return;
      systemLabel.textContent = mediaQuery.matches ? 'System (Dark)' : 'System (Light)';
    }

    function readStoredChoice() {
      try {
        const val = localStorage.getItem('color-scheme');
        return val === 'light' || val === 'dark' ? val : 'system';
      } catch {
        return 'system';
      }
    }

    function applyChoice(choice, persist = false) {
      const normalized = choice === 'light' || choice === 'dark' ? choice : 'system';
      meta.content = normalized === 'system' ? 'light dark' : normalized;

      if (persist) {
        try {
          if (normalized === 'system') {
            localStorage.removeItem('color-scheme');
          } else {
            localStorage.setItem('color-scheme', normalized);
          }
        } catch {
          // Storage blocked; keep in-memory state applied
        }
      }

      buttons.forEach((btn) => {
        btn.setAttribute('aria-pressed', String(btn.dataset.themeChoice === normalized));
      });
    }

    buttons.forEach((btn) => {
      btn.addEventListener('click', () => {
        applyChoice(btn.dataset.themeChoice, true);
      });
    });

    mediaQuery.addEventListener('change', updateSystemLabel);
    window.addEventListener('storage', (event) => {
      if (event.key === 'color-scheme' || event.key === null) {
        applyChoice(readStoredChoice(), false);
      }
    });

    updateSystemLabel();
    applyChoice(readStoredChoice(), false);
  }

  function initLegalDialog() {
    const dialog = document.getElementById('legalNoticeDialog');
    if (!dialog) return;

    const openButtons = document.querySelectorAll('[data-open-legal-dialog]');
    const closeBtn = document.getElementById('closeLegalDialogBtn');
    let supportsDisplayTransition;

    function canTransitionDisplay() {
      if (supportsDisplayTransition !== undefined) return supportsDisplayTransition;
      if (!window.CSS?.supports?.('transition-behavior', 'allow-discrete') || !document.body) {
        return false;
      }
      const probe = document.createElement('div');
      probe.style.cssText = 'transition: display 1s allow-discrete !important; display: block;';
      document.body.appendChild(probe);
      getComputedStyle(probe).display;
      probe.style.display = 'none';
      supportsDisplayTransition = getComputedStyle(probe).display === 'block';
      probe.remove();
      return supportsDisplayTransition;
    }

    function supportsTopLayerExit() {
      return Boolean(window.CSS?.supports?.('overlay', 'auto') && canTransitionDisplay());
    }

    async function closeLegalDialog() {
      if (!dialog.open) return;
      if (!supportsTopLayerExit()) {
        dialog.setAttribute('data-closing', '');
        const animations = dialog.getAnimations({ subtree: true });
        if (animations.length > 0) {
          await Promise.race([
            Promise.allSettled(animations.map((anim) => anim.finished)),
            new Promise((resolve) => setTimeout(resolve, 600))
          ]);
        }
        if (!dialog.hasAttribute('data-closing')) return;
        dialog.removeAttribute('data-closing');
      }
      dialog.close();
    }

    openButtons.forEach((btn) => {
      btn.addEventListener('click', () => {
        dialog.removeAttribute('data-closing');
        dialog.showModal();
      });
    });

    if (closeBtn) {
      closeBtn.addEventListener('click', () => {
        closeLegalDialog();
      });
    }

    dialog.addEventListener('cancel', (event) => {
      event.preventDefault();
      closeLegalDialog();
    });
  }

  function initAll() {
    initSwipeDrawer();
    initThemeSwitcher();
    initLegalDialog();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', initAll);
  } else {
    initAll();
  }
})();
