const fs = require('fs');
const path = require('path');
const ejs = require('ejs');

const rootDir = path.join(__dirname, '..');
const viewsDir = path.join(rootDir, 'src', 'views');
const publicDir = path.join(rootDir, 'src', 'public');
const assetsDir = path.join(rootDir, 'assets');
const distDir = path.join(rootDir, 'dist');

// Ensure output directories exist
[
  distDir,
  path.join(distDir, 'css'),
  path.join(distDir, 'js'),
  path.join(distDir, 'assets'),
  path.join(rootDir, 'css'),
  path.join(rootDir, 'js')
].forEach(dir => fs.mkdirSync(dir, { recursive: true }));

console.log('📦 Compiling modular templates into static distribution...');

// Render full modular index with partials
const indexPath = path.join(viewsDir, 'index.ejs');
const fullHtml = ejs.render(
  fs.readFileSync(indexPath, 'utf-8'),
  {
    title: 'D Bhattarai & Co | Chartered Accountants (Guwahati & Naharlagun)'
  },
  { filename: indexPath }
);

// Write dist/index.html and root index.html
fs.writeFileSync(path.join(distDir, 'index.html'), fullHtml, 'utf-8');
fs.writeFileSync(path.join(rootDir, 'index.html'), fullHtml, 'utf-8');
console.log('✅ Wrote dist/index.html and index.html (' + fullHtml.length + ' bytes)');

// Copy CSS to dist and root
const cssSource = path.join(publicDir, 'css', 'styles.css');
fs.copyFileSync(cssSource, path.join(distDir, 'css', 'styles.css'));
fs.copyFileSync(cssSource, path.join(rootDir, 'css', 'styles.css'));
console.log('✅ Synced css/styles.css');

// Copy JS bundles to dist and root
const jsFiles = ['drawer.js', 'compliance.js', 'consultation.js', 'app.js'];
jsFiles.forEach(file => {
  const src = path.join(publicDir, 'js', file);
  if (fs.existsSync(src)) {
    fs.copyFileSync(src, path.join(distDir, 'js', file));
    fs.copyFileSync(src, path.join(rootDir, 'js', file));
    console.log(`✅ Synced js/${file}`);
  }
});

// Copy Assets to dist
const assetFiles = fs.readdirSync(assetsDir);
assetFiles.forEach(file => {
  fs.copyFileSync(
    path.join(assetsDir, file),
    path.join(distDir, 'assets', file)
  );
});
console.log(`✅ Synced dist/assets/`);

console.log('🎉 Static modular build completed successfully!');
