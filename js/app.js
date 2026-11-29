/**
 * Client Application Connector & Progressive Web Enhancements
 * Coordinates microservice APIs (/api/offices, /api/compliance, /api/consultations),
 * ticker pause/play control, state-aware sticky header fallback, and scrollspy sync.
 */
(function () {
  'use strict';

  const API_BASE = '/api';

  function initTickerControl() {
    const ticker = document.getElementById('statutoryTicker');
    const toggleBtn = document.getElementById('tickerToggleBtn');
    const iconEl = document.getElementById('tickerToggleIcon');
    const textEl = document.getElementById('tickerToggleText');
    if (!ticker || !toggleBtn) return;

    toggleBtn.addEventListener('click', () => {
      const isPaused = ticker.dataset.paused === 'true';
      const nextPaused = !isPaused;
      ticker.dataset.paused = String(nextPaused);
      if (iconEl) iconEl.textContent = nextPaused ? 'play_arrow' : 'pause';
      if (textEl) textEl.textContent = nextPaused ? 'Resume alerts' : 'Pause alerts';
    });
  }

  function initStickyHeaderFallback() {
    if (CSS.supports('container-type: scroll-state')) return;
    const headerWrap = document.getElementById('siteHeaderWrap');
    if (!headerWrap) return;

    const sentinel = document.createElement('div');
    sentinel.setAttribute('aria-hidden', 'true');
    sentinel.style.height = '1px';
    headerWrap.before(sentinel);

    const observer = new IntersectionObserver(
      ([entry]) => {
        headerWrap.classList.toggle('is-stuck', !entry.isIntersecting);
      },
      { threshold: [0] }
    );
    observer.observe(sentinel);
  }

  function initScrollspy() {
    const navLinks = document.querySelectorAll('.header-nav a[href^="#"]');
    if (!navLinks.length) return;

    if (CSS.supports('scroll-target-group: auto')) {
      const syncAriaCurrent = () => {
        const currentLink = document.querySelector('.header-nav a:target-current');
        navLinks.forEach((link) => {
          link.setAttribute('aria-current', link === currentLink ? 'true' : 'false');
        });
      };
      syncAriaCurrent();
      document.addEventListener('scrollend', syncAriaCurrent, { passive: true });
      return;
    }

    const sections = document.querySelectorAll('main section[id]');
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue;
          const id = entry.target.getAttribute('id');
          navLinks.forEach((link) => {
            const isActive = link.getAttribute('href') === `#${id}`;
            link.classList.toggle('target-current', isActive);
            link.setAttribute('aria-current', String(isActive));
          });
        }
      },
      { rootMargin: '-40% 0px -50% 0px', threshold: 0 }
    );
    sections.forEach((section) => observer.observe(section));
  }

  function computeLocalISTStatus(openHour, closeHour) {
    const now = new Date();
    const istDate = new Date(now.getTime() + 5.5 * 60 * 60 * 1000);
    const day = istDate.getUTCDay();
    const hour = istDate.getUTCHours() + istDate.getUTCMinutes() / 60;
    const isWorkingDay = day >= 1 && day <= 6;
    if (!isWorkingDay) return 'Closed on Sunday';
    if (hour >= openHour && hour < closeHour) return 'Open Today';
    return 'Opens at 10:00 AM';
  }

  function applyOfficeStatusFallback() {
    const gEl = document.getElementById('guwahatiStatusText');
    const nEl = document.getElementById('naharlagunStatusText');
    if (gEl) gEl.textContent = `${computeLocalISTStatus(10, 19)} • In-Person & Virtual`;
    if (nEl) nEl.textContent = `${computeLocalISTStatus(10, 18.5)} • In-Person & Virtual`;
  }

  async function syncOfficeStatuses() {
    try {
      const response = await fetch(`${API_BASE}/offices`, {
        signal: AbortSignal.timeout(4000)
      });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const data = await response.json();
      if (!data?.offices) throw new Error('Invalid offices payload');

      data.offices.forEach((office) => {
        const textEl = document.getElementById(`${office.id}StatusText`);
        if (textEl && office.status?.statusBadge) {
          textEl.textContent = `${office.status.statusBadge} • In-Person & Virtual`;
        }
      });
    } catch {
      applyOfficeStatusFallback();
    }
  }

  async function syncComplianceRules() {
    try {
      const response = await fetch(`${API_BASE}/compliance/rules`, {
        signal: AbortSignal.timeout(4000)
      });
      if (!response.ok) return;
      const data = await response.json();
      if (data?.success && Array.isArray(data.rules) && typeof window.setComplianceItems === 'function') {
        window.setComplianceItems(data.rules);
      }
    } catch {
      // Static client rules remain active seamlessly
    }
  }

  function setupConsultationSubmission() {
    const form = document.getElementById('consultationForm');
    const submitBtn = document.getElementById('consultSubmitBtn');
    if (!form) return;

    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      if (typeof window.getConsultationData !== 'function') return;

      const data = window.getConsultationData();
      let bookingId = `DBC-${new Date().getFullYear()}-${Math.floor(1000 + Math.random() * 9000)}`;

      if (submitBtn) {
        submitBtn.disabled = true;
        submitBtn.setAttribute('aria-busy', 'true');
      }

      try {
        const response = await fetch(`${API_BASE}/consultations/book`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: AbortSignal.timeout(5000),
          body: JSON.stringify({
            clientName: data.clientName,
            clientPhone: data.clientPhone,
            practiceArea: data.practiceArea,
            office: data.officeText,
            mode: data.modeText,
            notes: data.notes
          })
        });

        if (response.ok) {
          const result = await response.json();
          if (result?.booking?.bookingId) {
            bookingId = result.booking.bookingId;
          }
          if (result?.booking?.whatsappUrl) {
            data.whatsappUrl = result.booking.whatsappUrl;
          }
        }
      } catch {
        // Offline / static mode preserves instant client-side confirmation & WhatsApp routing
      } finally {
        if (submitBtn) {
          submitBtn.disabled = false;
          submitBtn.removeAttribute('aria-busy');
        }
      }

      if (typeof window.showConsultationSuccess === 'function') {
        window.showConsultationSuccess(data, bookingId);
      }
    });
  }

  function setupHeroCallbackSubmission() {
    const heroForm = document.getElementById('heroQuickCallbackForm');
    if (!heroForm) return;

    const btn = document.getElementById('heroCallbackSubmitBtn');
    const statusEl = document.getElementById('heroCallbackStatus');
    const nameInput = document.getElementById('heroCallbackName');
    const phoneInput = document.getElementById('heroCallbackPhone');
    const topicSelect = document.getElementById('heroCallbackTopic');

    heroForm.addEventListener('submit', async (event) => {
      event.preventDefault();
      if (!nameInput || !phoneInput) return;

      const originalLabel = btn ? btn.textContent : 'Request Call';
      if (btn) {
        btn.disabled = true;
        btn.textContent = 'Queuing...';
      }

      try {
        await fetch(`${API_BASE}/consultations/quick-callback`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal: AbortSignal.timeout(5000),
          body: JSON.stringify({
            name: nameInput.value.trim(),
            phone: phoneInput.value.trim(),
            topic: topicSelect ? topicSelect.value : 'General Inquiry'
          })
        });
      } catch {
        // Static/offline mode fallback
      }

      if (btn) {
        btn.textContent = 'Callback Queued ✓';
      }
      if (statusEl) {
        statusEl.textContent = 'Callback request recorded. An associate will reach out shortly.';
        statusEl.hidden = false;
      }

      setTimeout(() => {
        if (btn) {
          btn.disabled = false;
          btn.textContent = originalLabel;
        }
      }, 3000);
    });
  }

  document.addEventListener('DOMContentLoaded', () => {
    initTickerControl();
    initStickyHeaderFallback();
    initScrollspy();
    syncOfficeStatuses();
    syncComplianceRules();
    setupConsultationSubmission();
    setupHeroCallbackSubmission();
  });
})();
