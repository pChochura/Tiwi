import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import { loadServerConfig } from './server/env.js';
import { handleStreamRequest } from './server/streamHandler.js';
import { handleProxyRequest } from './server/proxyHandler.js';
import { handleSyncRequest } from './server/syncHandler.js';
import { handleSubtitlesRequest } from './server/subtitlesHandler.js';
import { handleTtsRequest } from './server/ttsHandler.js';
import { handleDevicesRequest } from './server/devicesHandler.js';
import { handleIntroDbRequest } from './server/introDbHandler.js';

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
