// Playback analytics, mirrors Android's PlaybackAnalytics: one `play_started` per title, progress milestones
// (25/50/75/90 %) once each, and one `play_completed` at 95 % or when the next episode starts. Trailers are
// skipped. Only public TMDB keys and provider names are sent, never stream URLs.
import { analytics as defaultAnalytics } from './analytics.js';
import { AnalyticsEvent, contentData, nextPlayMilestone } from './analyticsEvents.js';

const COMPLETED_PERCENT = 95;
const RESUME_THRESHOLD_MS = 30_000;

/**
 * Every method takes a context: `{ item, source, positionMs, durationMs, watchMode, lektor }`, where `item`
 * is the playing MovieItem and `source` the active stream ({ serverName, quality }).
 */
export function createPlaybackAnalytics({ analytics = defaultAnalytics } = {}) {
  let titleUrl = null;
  let started = false;
  let completed = false;
  let lastMilestone = 0;

  function resetIfNewTitle(url) {
    if (url === titleUrl) return;
    titleUrl = url;
    started = false;
    completed = false;
    lastMilestone = 0;
  }

  function base(ctx) {
    return {
      ...contentData(ctx.item?.url, ctx.item?.isTvShow ?? null),
      provider: ctx.source?.serverName || undefined,
      quality: ctx.source?.quality || undefined,
      watch_mode: ctx.watchMode || undefined,
      lektor: Boolean(ctx.lektor),
    };
  }

  function complete(ctx, trigger) {
    if (completed) return;
    completed = true;
    analytics.track(AnalyticsEvent.PLAY_COMPLETED, { ...base(ctx), trigger });
  }

  return {
    onPlaying(ctx) {
      const item = ctx.item;
      if (!item || item.isTrailer || !ctx.source) return;
      resetIfNewTitle(item.url);
      if (started) return;
      started = true;
      analytics.track(AnalyticsEvent.PLAY_STARTED, { ...base(ctx), resumed: (ctx.positionMs || 0) > RESUME_THRESHOLD_MS });
    },

    onPosition(ctx) {
      const item = ctx.item;
      if (!item || item.isTrailer || !(ctx.durationMs > 0)) return;
      resetIfNewTitle(item.url);
      if (!started) return;
      const percent = Math.max(0, Math.min(100, Math.floor(((ctx.positionMs || 0) * 100) / ctx.durationMs)));
      const milestone = nextPlayMilestone(percent, lastMilestone);
      if (milestone !== null) {
        lastMilestone = milestone;
        analytics.track(AnalyticsEvent.PLAY_PROGRESS, { ...base(ctx), percent: milestone });
      }
      if (percent >= COMPLETED_PERCENT) complete(ctx, 'position');
    },

    onSourceSwitched(ctx, reason) {
      analytics.track(AnalyticsEvent.SOURCE_SWITCHED, { ...base(ctx), reason });
    },

    onAllSourcesFailed(ctx, sources) {
      analytics.track(AnalyticsEvent.PLAY_FAILED, { ...base(ctx), sources });
    },

    /** The current episode ended or the user skipped to the next one. */
    onNextEpisode(ctx) {
      if (started) complete(ctx, 'next_episode');
      analytics.track(AnalyticsEvent.NEXT_EPISODE_PLAYED, base(ctx));
    },

    onSubtitleSelected(ctx, enabled) {
      analytics.track(AnalyticsEvent.SUBTITLES_SELECTED, { ...base(ctx), enabled: Boolean(enabled) });
    },

    onLektorToggled(ctx, enabled) {
      analytics.track(AnalyticsEvent.LEKTOR_TOGGLED, { ...base(ctx), enabled: Boolean(enabled) });
    },
  };
}
