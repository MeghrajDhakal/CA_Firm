const path = require('path');
const express = require('express');
const cors = require('cors');

// Import Decoupled Microservices
const complianceService = require('./services/compliance-service');
const consultationService = require('./services/consultation-service');
const officesService = require('./services/offices-service');

const app = express();
const PORT = process.env.PORT || 3000;

// Security & Companion Headers
app.use((req, res, next) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin');
  res.setHeader('X-Frame-Options', 'SAMEORIGIN');
  res.setHeader('Cross-Origin-Opener-Policy', 'same-origin-allow-popups');
  res.setHeader('Permissions-Policy', 'camera=(), microphone=(), geolocation=()');
  next();
});

// Middleware
app.use(cors());
app.use(express.json({ limit: '64kb' }));
app.use(express.urlencoded({ extended: true, limit: '64kb' }));

// Static Assets (Single Canonical Source per Asset Type)
app.use(express.static(path.join(__dirname, 'src', 'public')));
app.use('/assets', express.static(path.join(__dirname, 'assets')));
app.use('/css', express.static(path.join(__dirname, 'src', 'public', 'css')));
app.use('/js', express.static(path.join(__dirname, 'src', 'public', 'js')));

// View Engine Setup (EJS with Modular Partials)
app.set('view engine', 'ejs');
app.set('views', path.join(__dirname, 'src', 'views'));

// Mount Microservices behind API Gateway
app.use('/api/compliance', complianceService);
app.use('/api/consultations', consultationService);
app.use('/api/offices', officesService);

// Health Check & Gateway Diagnostics
app.get('/health', (req, res) => {
  res.json({
    status: 'healthy',
    timestamp: new Date().toISOString(),
    services: {
      gateway: 'online',
      complianceService: 'online',
      consultationService: 'online',
      officesService: 'online'
    },
    version: '2.1.0-modern'
  });
});

// Primary Web Route: Modular Template Composition
app.get('/', (req, res) => {
  res.render('index', {
    title: 'D Bhattarai & Co | Chartered Accountants (Guwahati & Naharlagun)'
  });
});

// Fallback direct static route
app.get('/static', (req, res) => {
  res.sendFile(path.join(__dirname, 'dist', 'index.html'));
});

if (require.main === module) {
  app.listen(PORT, () => {
    console.log(`=======================================================`);
    console.log(`D Bhattarai & Co | Chartered Accountants`);
    console.log(`API Gateway & Modular Web Server running on port ${PORT}`);
    console.log(`http://localhost:${PORT}`);
    console.log(`=======================================================`);
  });
}

module.exports = app;
