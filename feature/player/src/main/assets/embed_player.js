/*
 * Runs in every frame of an embed page (see EmbedPlayer.kt). It presses play until the film starts, shows
 * nothing but the film, and lets the native player drive it over the `tiwiPlayer` message channel.
 *
 * Challenge widgets are never touched: the script only reports that one is waiting for the viewer.
 */
(function () {
  'use strict';
  if (window.__tiwiEmbed || typeof tiwiPlayer === 'undefined') return;
  if (/(^|\.)challenges\.cloudflare\.com$/.test(location.hostname)) return;
  window.__tiwiEmbed = true;

  var TICK_MS = 400;
  // Anything shorter is a pre-roll ad, not a film or an episode.
  var MIN_CONTENT_SECONDS = 60;
  var CHALLENGE_GRACE_MS = 6000;
  var SEEK_GIVE_UP_MS = 15000;
  var CLICK_INTERVAL_MS = 2500;
  var MAX_CLICKS = 6;
  var PLAY_BUTTONS = [
    '#vid_play', '.jw-icon-display', '.jw-display-icon-container', '.vjs-big-play-button', '.plyr__control--overlaid',
    '[data-plyr="play"]', '.fp-play', '.pb-play-ico', '.play-btn', '.player-play', '#play', '[data-play]',
    'button[aria-label*="play" i]', 'button[title*="play" i]',
    '[class*="play-button" i]', '[class*="playbutton" i]', '[class*="play_button" i]', '[id*="play-button" i]'
  ].join(',');
  var SKIP_BUTTONS = '.jw-skip, .videoAdUiSkipButton, .vast-skip-button, .skip-button, [class*="skip-ad" i]';
  var AD_CONTAINERS = '.vjs-ad-playing, .jw-flag-ads, .jw-flag-ad-playing, .ima-ad-container, [data-ad-container]';
  var DEAD_TEXTS = ['video not found', 'file was deleted', 'no longer available', 'file not found',
    'deleted by the owner', "can't find the file", "can't find the video", 'video deleted',
    'video has been removed', 'video is not available', 'plik został usunięty', 'strona jest na sprzedaż',
    'użytkowników został wyczerpany', 'dostępny dla użytkowników premium'];

  // Hosters that shut down. Their domains now only show ads.
  var DEAD_HOSTS = /(^|\.)userload\.co$/;

  // What the viewer asked for. The native side sends it as soon as this frame says hello.
  var wanted = { playing: true, rate: 1, volume: 1, fit: 'contain', startAt: 0 };
  var film = null;
  // The film plays from the right position and may be shown and heard.
  var ready = false;
  var startSeekAt = 0;
  var clicks = new WeakMap();
  var challengeSince = 0;
  var challengeReported = false;
  var deadReported = false;

  function send(message) { tiwiPlayer.postMessage(JSON.stringify(message)); }

  // CDA's player takes "Version/4.0", which every WebView sends, for the old Android browser and crashes in
  // the mode it has for it. Its browser check still sees the real value.
  if (location.hostname === 'ebd.cda.pl') {
    var userAgent = navigator.userAgent;
    Object.defineProperty(navigator, 'userAgent', {
      get: function () { return window._cf_chl_opt ? userAgent : userAgent.replace(/Version\/\S+ /, ''); }
    });
  }

  // Pop-ups and pop-unders would replace the player page.
  try { window.open = function () { return null; }; } catch (e) { /* frozen by the page */ }

  // --- Showing only the film ---

  var STYLE =
    'html,body{margin:0!important;padding:0!important;overflow:hidden!important;background:#000!important}' +
    '*,*::before,*::after{visibility:hidden!important;transition:none!important;animation:none!important}' +
    '[data-tiwi-path]{transform:none!important;filter:none!important;perspective:none!important;' +
    'contain:none!important;will-change:auto!important;clip-path:none!important;opacity:1!important;' +
    'backdrop-filter:none!important;container-type:normal!important}' +
    '[data-tiwi-target]{visibility:visible!important;display:block!important;position:fixed!important;' +
    'inset:0!important;width:100vw!important;height:100vh!important;min-width:0!important;min-height:0!important;' +
    'max-width:none!important;max-height:none!important;margin:0!important;padding:0!important;border:0!important;' +
    'transform:none!important;opacity:1!important;background:#000!important;z-index:2147483647!important}' +
    'video::-webkit-media-controls{display:none!important}';
  var sheet = null;

  function isolate(element) {
    if (!sheet) {
      // A constructed sheet is not subject to the page's style CSP.
      sheet = new CSSStyleSheet();
      sheet.replaceSync(STYLE);
    }
    if (document.adoptedStyleSheets.indexOf(sheet) < 0) {
      document.adoptedStyleSheets = document.adoptedStyleSheets.concat(sheet);
    }
    if (element.hasAttribute('data-tiwi-target') && element.parentElement.hasAttribute('data-tiwi-path')) return;
    document.querySelectorAll('[data-tiwi-target],[data-tiwi-path]').forEach(function (old) {
      old.removeAttribute('data-tiwi-target');
      old.removeAttribute('data-tiwi-path');
    });
    element.setAttribute('data-tiwi-target', '');
    for (var parent = element.parentElement; parent; parent = parent.parentElement) {
      parent.setAttribute('data-tiwi-path', '');
    }
  }

  function claimParentFrame() {
    if (window.parent !== window) window.parent.postMessage({ tiwiEmbed: 'claim' }, '*');
  }

  window.addEventListener('message', function (event) {
    if (!event.data || event.data.tiwiEmbed !== 'claim') return;
    var frames = document.querySelectorAll('iframe');
    for (var i = 0; i < frames.length; i++) {
      if (frames[i].contentWindow === event.source) {
        isolate(frames[i]);
        claimParentFrame();
        return;
      }
    }
  });

  // --- Finding and starting the film ---

  function isAd(video) {
    return !!video.closest(AD_CONTAINERS) || (video.duration > 0 && video.duration < MIN_CONTENT_SECONDS);
  }

  function findFilm() {
    if (film && film.isConnected && !isAd(film)) return film;
    var best = null;
    var bestArea = -1;
    document.querySelectorAll('video').forEach(function (video) {
      if (isAd(video)) return;
      var area = video.offsetWidth * video.offsetHeight;
      if (area > bestArea) {
        best = video;
        bestArea = area;
      }
    });
    return best;
  }

  function leavesThePage(element) {
    var link = element.closest('a[href]');
    return !!link && !/^(#|javascript:|$)/i.test(link.getAttribute('href').trim());
  }

  function press(element) {
    var state = clicks.get(element) || { count: 0, at: 0 };
    if (state.count >= MAX_CLICKS || Date.now() - state.at < CLICK_INTERVAL_MS) return;
    clicks.set(element, { count: state.count + 1, at: Date.now() });
    element.click();
  }

  function pressPlay() {
    // Ekino's own step: "Przejdź do odtwarzacza". On the player page behind it the same button leads back.
    var next = location.pathname.indexOf('/watch/f/') === 0 &&
      document.querySelector('a.buttonprch[href]:not([href=""]):not([href="#"])');
    if (next) {
      if (!clicks.has(next)) {
        clicks.set(next, { count: 1, at: Date.now() });
        location.href = next.href;
      }
      return;
    }
    // Doodstream links may point at the download page, whose own player is empty. The player lives at /e/.
    var dood = /^\/d\/(\w+)$/.exec(location.pathname);
    if (dood && document.querySelector('iframe[src*="/e/"]')) {
      location.replace('/e/' + dood[1]);
      return;
    }
    // So may SaveFiles links.
    var saveFiles = location.hostname === 'savefiles.com' && /^\/(\w{12})$/.exec(location.pathname);
    if (saveFiles) {
      location.replace('/e/' + saveFiles[1]);
      return;
    }
    // MixDrop lost its old domain, which now only shows ads. Its videos kept their names on the new one.
    if (location.hostname === 'mixdrop.co' && /^\/[ef]\/\w+/.test(location.pathname)) {
      location.replace('https://mixdrop.ag' + location.pathname.replace(/^\/f\//, '/e/'));
      return;
    }
    document.querySelectorAll(SKIP_BUTTONS).forEach(press);
    var buttons = document.querySelectorAll(PLAY_BUTTONS);
    for (var i = 0; i < buttons.length; i++) {
      if (buttons[i].getClientRects().length && !leavesThePage(buttons[i])) {
        press(buttons[i]);
        return;
      }
    }
  }

  function start(video) {
    // Without a source play() would only mark it as playing, and the page's button would then pause it.
    if (video.networkState === HTMLMediaElement.NETWORK_EMPTY) return pressPlay();
    var started = video.play();
    if (started) started.catch(function () { /* retried on the next tick */ });
    if (video.readyState < 2) pressPlay();
  }

  // --- Following the native player ---

  function applyWanted() {
    if (!film) return;
    film.style.setProperty('object-fit', wanted.fit, 'important');
    if (film.playbackRate !== wanted.rate) film.playbackRate = wanted.rate;
    if (!ready) {
      film.muted = true;
      return;
    }
    if (film.muted) film.muted = false;
    if (Math.abs(film.volume - wanted.volume) > 0.001) film.volume = wanted.volume;
    if (wanted.playing && film.paused && !film.ended) film.play().catch(function () { /* reported as paused */ });
    if (!wanted.playing && !film.paused) film.pause();
  }

  tiwiPlayer.onmessage = function (event) {
    var command = JSON.parse(event.data);
    ['playing', 'rate', 'volume', 'fit', 'startAt'].forEach(function (key) {
      if (command[key] !== undefined) wanted[key] = command[key];
    });
    if (command.seekTo !== undefined) {
      if (ready) film.currentTime = command.seekTo; else wanted.startAt = command.seekTo;
    }
    applyWanted();
  };

  function report() {
    if (!film || !ready) return;
    send({
      type: 'state',
      position: film.currentTime,
      duration: isFinite(film.duration) ? film.duration : 0,
      buffering: film.seeking || (film.readyState < 3 && !film.ended),
      paused: film.paused && !film.ended,
      ended: film.ended,
      width: film.videoWidth,
      height: film.videoHeight
    });
  }

  function adopt(video) {
    if (film === video) return;
    if (film && ready) {
      // The page swapped the element (quality switch, reload): carry on from the same place.
      wanted.startAt = film.currentTime || wanted.startAt;
      send({ type: 'lost' });
    }
    film = video;
    ready = false;
    startSeekAt = 0;
    video.removeAttribute('controls');
    ['timeupdate', 'seeking', 'seeked', 'waiting', 'playing', 'pause', 'ended', 'durationchange']
      .forEach(function (name) { video.addEventListener(name, function () { if (film === video) report(); }); });
    video.addEventListener('error', function () {
      if (film === video && ready) send({ type: 'error' });
    });
    applyWanted();
  }

  function prepare() {
    if (film.readyState < 2 || !film.videoWidth || !(film.duration > 0)) return start(film);
    if (wanted.startAt > 0 && wanted.startAt < film.duration - 1) {
      if (!startSeekAt) {
        startSeekAt = Date.now();
        film.currentTime = wanted.startAt;
        return undefined;
      }
      var arrived = !film.seeking && film.readyState >= 3 && Math.abs(film.currentTime - wanted.startAt) < 5;
      if (!arrived && Date.now() - startSeekAt < SEEK_GIVE_UP_MS) return undefined;
    }
    if (film.paused && wanted.playing) return start(film);
    ready = true;
    isolate(film);
    claimParentFrame();
    applyWanted();
    report();
    return undefined;
  }

  // Ads start videos of their own; only the film may be heard.
  document.addEventListener('play', function (event) {
    if (event.target !== film || !ready) event.target.muted = true;
  }, true);

  // --- Things only the native side can handle ---

  // Some hosters ask to confirm being human with a button that looks like "play". That is for the viewer too.
  function humanGate() {
    var gates = document.querySelectorAll('[class*="captcha" i], [id*="captcha" i]');
    for (var i = 0; i < gates.length; i++) {
      if (gates[i].offsetWidth > 100 && gates[i].offsetHeight > 50) return gates[i];
    }
    return null;
  }

  function isChallengeWaiting() {
    if (window._cf_chl_opt || humanGate()) return true;
    var answer = document.querySelector('[name="cf-turnstile-response"], [name="g-recaptcha-response"]');
    return !!answer && !answer.value;
  }

  function reportChallenge(waiting) {
    if (!waiting) challengeSince = 0; else if (!challengeSince) challengeSince = Date.now();
    // Most challenges pass by themselves; the viewer is only asked when this one does not.
    var needsViewer = waiting && Date.now() - challengeSince > CHALLENGE_GRACE_MS;
    if (needsViewer === challengeReported) return;
    challengeReported = needsViewer;
    send({ type: 'challenge', waiting: needsViewer });
  }

  /** The page itself, or the hoster's page when Ekino puts it in a frame (/watch.php). Other frames may be ads. */
  function isPlayerPage() {
    var parents = location.ancestorOrigins;
    return parents.length === 0 || (parents.length === 1 && /^https:\/\/(www\.)?ekino[\w-]*\./.test(parents[0]));
  }

  /** The page says nothing about it, but there is no film behind this link. */
  function leadsNowhere() {
    if (DEAD_HOSTS.test(location.hostname)) return true;
    // Ekino writes the link into the page on the server, for its button or for the script that opens the player.
    // It is empty when the site has lost the video, and that script then reloads the page again and again.
    if (location.pathname.indexOf('/watch/f/') === 0) {
      return window.url === '' || !!document.querySelector('a.buttonprch[href=""]');
    }
    if (!isPlayerPage()) return false;
    // Hosters such as UPZone send a removed file to their front page. A player page always names its video.
    var isFrontPage = /^\/(index\.\w+)?$/.test(location.pathname) && !location.search && !location.hash;
    return isFrontPage || /^404\b/.test(document.title);
  }

  function reportDead() {
    if (deadReported) return true;
    // The title is there before the body, which can wait a long time for the page's scripts.
    var text = document.body ? document.body.innerText : '';
    // A long page may mention these words for other reasons; its title does not.
    text = (document.title + '\n' + (text.length > 1000 ? '' : text)).toLowerCase();
    if (leadsNowhere() || DEAD_TEXTS.some(function (dead) { return text.indexOf(dead) >= 0; })) {
      deadReported = true;
      send({ type: 'error' });
    }
    return deadReported;
  }

  function tick() {
    var video = findFilm();
    if (video) {
      adopt(video);
      if (!ready) {
        prepare();
      } else {
        isolate(film);
        claimParentFrame();
        applyWanted();
      }
      return;
    }
    if (reportDead()) return;
    var waiting = isChallengeWaiting();
    reportChallenge(waiting);
    if (waiting || !document.body) return;
    pressPlay();
  }

  window.addEventListener('pagehide', function () { if (ready) send({ type: 'lost' }); });
  send({ type: 'hello', top: window.parent === window });
  setInterval(tick, TICK_MS);
  // A page that keeps reloading may not live until the first tick.
  document.addEventListener('DOMContentLoaded', reportDead);
})();
