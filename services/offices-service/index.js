const express = require('express');
const router = express.Router();

const OFFICES = {
  guwahati: {
    id: 'guwahati',
    name: 'Guwahati Central Chamber',
    state: 'Assam',
    address: 'Aditya Tower, 3rd Floor, G.S. Road, Christian Basti, Guwahati, Assam 781005',
    phone: '+91 87984 78199',
    landline: '+91 361 297 0000',
    email: 'info@dbhattarai.co.in',
    mapsUrl: 'https://maps.google.com/?q=Christian+Basti+Guwahati+Assam',
    hours: 'Monday – Saturday: 10:00 AM – 7:00 PM',
    operatingDays: [1, 2, 3, 4, 5, 6], // Mon-Sat
    openHour: 10,
    closeHour: 19,
    description: 'Central practice facility handling corporate audits, high-value GST litigation, and state advisory mandates.'
  },
  naharlagun: {
    id: 'naharlagun',
    name: 'Naharlagun Branch Office',
    state: 'Arunachal Pradesh',
    address: 'Near Clock Tower, E-Sector, Naharlagun, Papum Pare, Arunachal Pradesh 791110',
    phone: '+91 87984 78199',
    landline: '+91 360 224 0000',
    email: 'arunachal@dbhattarai.co.in',
    mapsUrl: 'https://maps.google.com/?q=Clock+Tower+Naharlagun+Arunachal+Pradesh',
    hours: 'Monday – Saturday: 10:00 AM – 6:30 PM',
    operatingDays: [1, 2, 3, 4, 5, 6],
    openHour: 10,
    closeHour: 18.5,
    description: 'Regional gateway facilitating border-region commerce, tribal tax advisory, and infrastructure contractor compliance.'
  }
};

/**
 * Calculates whether an office is currently open based on IST (UTC+5:30).
 */
function getOfficeCurrentStatus(office) {
  // Compute current date in Indian Standard Time (UTC+5:30)
  const utcNow = new Date();
  const istOffset = 5.5 * 60 * 60 * 1000;
  const istDate = new Date(utcNow.getTime() + istOffset);

  const dayOfWeek = istDate.getUTCDay(); // 0=Sun, 1=Mon, ..., 6=Sat
  const hours = istDate.getUTCHours() + istDate.getUTCMinutes() / 60;

  const isOperatingDay = office.operatingDays.includes(dayOfWeek);
  const isWithinHours = hours >= office.openHour && hours < office.closeHour;
  const isOpen = isOperatingDay && isWithinHours;

  return {
    isOpen,
    statusBadge: isOpen ? 'Open Today' : (isOperatingDay ? 'Opens at 10:00 AM' : 'Closed on Sunday'),
    currentIST: istDate.toISOString()
  };
}

// GET /api/offices
router.get('/', (req, res) => {
  const officeList = Object.values(OFFICES).map(office => {
    const status = getOfficeCurrentStatus(office);
    return {
      ...office,
      status
    };
  });

  res.json({
    success: true,
    count: officeList.length,
    offices: officeList
  });
});

// GET /api/offices/:id
router.get('/:id', (req, res) => {
  const office = OFFICES[req.params.id.toLowerCase()];
  if (!office) {
    return res.status(404).json({
      success: false,
      error: `Office '${req.params.id}' not found.`
    });
  }

  const status = getOfficeCurrentStatus(office);
  res.json({
    success: true,
    office: {
      ...office,
      status
    }
  });
});

// GET /api/offices/:id/status
router.get('/:id/status', (req, res) => {
  const office = OFFICES[req.params.id.toLowerCase()];
  if (!office) {
    return res.status(404).json({ success: false, error: 'Office not found' });
  }
  res.json({
    success: true,
    id: office.id,
    ...getOfficeCurrentStatus(office)
  });
});

module.exports = router;
