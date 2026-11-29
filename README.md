# D Bhattarai & Co | Modern Web Architecture & Microservices Platform

An institutional, high-performance web platform for **D Bhattarai & Co (Chartered Accountants)** serving Guwahati (Assam), Naharlagun (Arunachal Pradesh), and clients across Northeast India. Built with a modular EJS template architecture, self-hosted layered modern CSS design tokens, and decoupled Express microservices.

---

## Architecture Overview

1. **Modern Frontend & Template Layer**: Modular EJS partials styled with layered CSS (`@layer reset, tokens, base, layout, components, utilities`), adaptive `light-dark()` color schemes, native top-layer `<dialog>` overlays, scroll-driven progressive animations, and accessible `:user-invalid` form validation.
2. **Decoupled Backend Microservices & API Gateway (`server.js`)**: Express API Gateway unifying Statutory Compliance (`/api/compliance`), Consultation Bookings (`/api/consultations`), and Regional Office Status (`/api/offices`).

---

## Project Directory Structure

```
website_redesign/
├── assets/                          # Firm emblem & partner portrait (PNG/JPG + WebP)
├── css/                             # Root-synced compiled CSS output
├── dist/                            # Standalone static distribution (`npm run build`)
├── index.html                       # Root-synced static HTML entry point
├── js/                              # Root-synced client scripts
├── package.json                     # Node.js manifest & scripts
├── DESIGN.md                        # "Sovereign Fiduciary" design specification
├── README.md                        # Platform documentation
├── scripts/
│   └── build.js                     # Static EJS compiler & asset synchronizer
├── server.js                        # Express API Gateway & Web Server
├── services/                        # Decoupled Microservices
│   ├── compliance-service/          # Statutory deadlines, calendar & urgency API
│   ├── consultation-service/        # Booking validation, sanitization & WhatsApp links
│   └── offices-service/             # Guwahati & Naharlagun IST open/close status
└── src/
    ├── public/                      # Canonical static CSS & client JS modules
    │   ├── css/styles.css           # Layered CSS design system & light/dark themes
    │   └── js/
    │       ├── drawer.js            # Swipeable <dialog> drawer, theme toggle & legal modal
    │       ├── compliance.js        # Statutory calendar & live urgency radar engine
    │       ├── consultation.js      # Accessible validation, ARIA sync & booking UI
    │       └── app.js               # Microservice connector, scrollspy & ticker controls
    └── views/                       # Modular EJS templates
        ├── index.ejs                # Main document orchestrator
        └── partials/                # Section partials (head, drawer, header, hero, etc.)
```

---

## Getting Started

### Run Full-Stack Gateway & Microservices
```bash
npm start
# Live at http://localhost:3000
```

### Build Static Distribution
```bash
npm run build
```
Compiles `src/views/index.ejs`, `src/public/css/styles.css`, `src/public/js/*`, and `assets/*` into `dist/` (and syncs root `index.html`, `css/`, and `js/`).
