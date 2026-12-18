import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App.jsx';
import './styles/index.css';
import './styles/screens.css';
import { initTelemetry } from './telemetry/init.js';
import { registerServiceWorker } from './offline/swClient.js';

initTelemetry();

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);

if (import.meta.env.PROD) registerServiceWorker();
