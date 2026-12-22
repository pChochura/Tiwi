import fs from 'node:fs';
import path from 'node:path';
import { build as viteBuild, defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import { loadServerConfig } from './server/env.js';
import { handleStreamRequest } from './server/streamHandler.js';
import { handleProxyRequest } from './server/proxyHandler.js';
import { handleSyncRequest } from './server/syncHandler.js';
import { handleSubtitlesRequest } from './server/subtitlesHandler.js';
import { handleTtsRequest } from './server/ttsHandler.js';
import { handleDevicesRequest } from './server/devicesHandler.js';
import { handleIntroDbRequest } from './server/introDbHandler.js';
import { handleTrailerRequest } from './server/trailerHandler.js';
import { collectPrecacheManifest, manifestVersion } from './scripts/sw-manifest.js';

function attachApiMiddleware(middlewares, viteEnv) {
  middlewares.use('/env.js', (req, res) => {
    const config = loadServerConfig(process.cwd(), viteEnv);
    res.writeHead(200, {
      'Content-Type': 'application/javascript; charset=utf-8',
      'Cache-Control': 'no-cache',
    });
    res.end(
      `window.__ENV__ = ${JSON.stringify({
        VITE_TMDB_API_KEY: config.tmdbApiKey || '',
        VITE_STREAM_API_CONFIGURED: config.streamApiBaseUrl ? 'true' : '',
      })};`
    );
  });
  middlewares.use('/api/stream', (req, res) => handleStreamRequest(req, res, viteEnv));
  middlewares.use('/api/proxy', (req, res) => handleProxyRequest(req, res));
  middlewares.use('/api/sync', (req, res) => handleSyncRequest(req, res, viteEnv));
  middlewares.use('/api/subtitles', (req, res) => handleSubtitlesRequest(req, res, viteEnv));
  middlewares.use('/api/tts', (req, res) => handleTtsRequest(req, res));
  middlewares.use('/api/devices', (req, res) => handleDevicesRequest(req, res, viteEnv));
  middlewares.use('/api/introdb', (req, res) => handleIntroDbRequest(req, res));
  middlewares.use('/api/trailer', (req, res) => handleTrailerRequest(req, res));
}


// Builds src/sw/sw.js into dist/sw.js after the app bundle, with the list of built files to precache.
function tiwiServiceWorkerPlugin() {
  let root = process.cwd();
  let outDir = path.resolve(root, 'dist');
  return {
    name: 'tiwi-service-worker',
    apply: 'build',
    configResolved(resolved) {
      root = resolved.root;
      outDir = path.resolve(root, resolved.build.outDir);
    },
    async closeBundle() {
      const manifest = collectPrecacheManifest(outDir);
      const indexFile = path.join(outDir, 'index.html');
      const indexHtml = fs.existsSync(indexFile) ? fs.readFileSync(indexFile, 'utf8') : '';
      await viteBuild({
        configFile: false,
        root,
        logLevel: 'warn',
        publicDir: false,
        define: {
          __SW_VERSION__: JSON.stringify(manifestVersion(manifest, indexHtml)),
          __PRECACHE_MANIFEST__: JSON.stringify(manifest),
        },
        build: {
          outDir,
          emptyOutDir: false,
          copyPublicDir: false,
          minify: true,
          lib: {
            entry: path.resolve(root, 'src/sw/sw.js'),
            formats: ['iife'],
            name: 'TiwiServiceWorker',
            fileName: () => 'sw.js',
          },
        },
      });
    },
  };
}

export default defineConfig(({ mode }) => {
  const viteEnv = loadEnv(mode, process.cwd(), '');
  const config = loadServerConfig(process.cwd(), viteEnv);

  return {
    envPrefix: ['VITE_'],
    define: {
      'import.meta.env.VITE_TMDB_API_KEY': JSON.stringify(config.tmdbApiKey),
      'import.meta.env.VITE_STREAM_API_CONFIGURED': JSON.stringify(config.streamApiBaseUrl ? 'true' : ''),
    },
    plugins: [
      react(),
      tiwiServiceWorkerPlugin(),
      {
        name: 'tiwi-api-proxy',
        configureServer(server) {
          attachApiMiddleware(server.middlewares, viteEnv);
        },
        configurePreviewServer(server) {
          attachApiMiddleware(server.middlewares, viteEnv);
        },
      },
    ],
    build: {
      rollupOptions: {
        output: {
          manualChunks(id) {
            if (!id.includes('node_modules')) return undefined;
            if (/node_modules\/(react|react-dom|scheduler)\//.test(id)) return 'react';
            if (/node_modules\/hls\.js\//.test(id)) return 'hls';
            return undefined;
          },
        },
      },
    },
    server: {
      port: 3000,
      allowedHosts: true,
    },
  };
});
