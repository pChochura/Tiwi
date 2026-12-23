import React, { useMemo } from 'react';
import { PromptType } from '../data/api/homeSectionPlanner.js';
import { seededShuffle } from '../data/api/rowRandom.js';
import { promptCardId } from '../focus/focusRestoration.js';
import PromptCard from './PromptCard.jsx';
import {
  IconBlock,
  IconBookmarkBorder,
  IconCheck,
  IconDice,
  IconFavorite,
  IconPlay,
  IconRemove,
  IconReplay,
  IconTrailer,
  IconVisibilityOff,
} from './Icons.jsx';

const SURPRISE_BACKDROP_COUNT = 4;

/** The Surprise me and mood backdrops per screen, kept for the whole session. */
const sessionBackdrops = new Map();

/**
 * A few random backdrops for the centered cards (Surprise me, mood). TMDB has no collage endpoint,
 * so the card blurs these side by side into one mashup. Picked once per session and screen, when
 * the first titles arrive, so the background never changes under the user.
 */
export function useSurpriseBackdrops(scopeKey, titles) {
  return useMemo(() => {
    if (!sessionBackdrops.get(scopeKey)?.length) {
      const urls = [...new Set(titles.map((m) => m.backgroundUrl).filter(Boolean))];
      sessionBackdrops.set(
        scopeKey,
        seededShuffle(urls, Math.random).slice(0, SURPRISE_BACKDROP_COUNT),
      );
    }
    return sessionBackdrops.get(scopeKey);
  }, [scopeKey, titles]);
}

/** Icons of the three buttons of each prompt type (undefined: none). */
const ICONS = {
  [PromptType.DID_YOU_LIKE]: [<IconFavorite size={18} />, <IconBlock size={18} />],
  [PromptType.FINISH_STARTED]: [<IconPlay size={18} />, <IconBlock size={18} />],
  [PromptType.WHAT_THINK]: [<IconBookmarkBorder size={18} />, <IconBlock size={18} />],
  [PromptType.SURPRISE]: [<IconDice size={18} />, null],
  [PromptType.REWATCH]: [<IconReplay size={18} />, <IconVisibilityOff size={18} />],
  [PromptType.SIMILAR]: [<IconPlay size={18} />, <IconBlock size={18} />],
  [PromptType.NEW_SEASON]: [<IconPlay size={18} />, <IconBookmarkBorder size={18} />],
  [PromptType.RATE]: [<IconFavorite size={18} />, <IconCheck size={18} />, <IconBlock size={18} />],
  [PromptType.WATCHLIST_NUDGE]: [<IconPlay size={18} />, <IconRemove size={18} />],
  [PromptType.MOOD]: [null, null, null],
  [PromptType.DISCOVER]: [<IconTrailer size={18} />, null],
};

/** Moods, the trailer feed and Surprise me sit centered on a blurred collage; the others show their title's image. */
function isCentered(type) {
  return (
    type === PromptType.SURPRISE || type === PromptType.MOOD || type === PromptType.DISCOVER
  );
}

/** Busy flags of the three buttons, from `prompts.busy` ('surprise' or a mood key). */
function busyFlags(prompt, busy) {
  if (!busy) return [false, false, false];
  if (prompt.type === PromptType.SURPRISE) return [busy === 'surprise', false, false];
  if (prompt.type === PromptType.MOOD) return prompt.moods.map((m) => busy === m.key);
  return [false, false, false];
}

/** One prompt card of a screen, wired to the actions of `prompts` (from useHomePrompts). */
export default function PromptSlot({ prompt, prompts, backdrops }) {
  const text = prompts.describe(prompt);
  const centered = isCentered(prompt.type);
  const imageUrl = centered ? '' : prompt.item?.backgroundUrl || prompt.item?.posterUrl || '';
  const [primaryIcon, secondaryIcon, tertiaryIcon] = ICONS[prompt.type] || [];
  const [primaryBusy, secondaryBusy, tertiaryBusy] = busyFlags(prompt, prompts.busy);
  return (
    <PromptCard
      id={promptCardId(prompt.id)}
      title={text.title}
      subtitle={text.subtitle}
      description={text.description}
      imageUrl={imageUrl}
      backgroundUrls={centered ? backdrops : imageUrl ? [imageUrl] : []}
      centered={centered}
      primaryLabel={text.primaryLabel}
      primaryIcon={primaryIcon}
      secondaryLabel={text.secondaryLabel}
      secondaryIcon={text.secondaryLabel ? secondaryIcon : null}
      tertiaryLabel={text.tertiaryLabel}
      tertiaryIcon={text.tertiaryLabel ? tertiaryIcon : null}
      isBusy={primaryBusy}
      isSecondaryBusy={secondaryBusy}
      isTertiaryBusy={tertiaryBusy}
      onPrimary={() => prompts.primary(prompt)}
      onSecondary={() => prompts.secondary(prompt)}
      onTertiary={() => prompts.tertiary(prompt)}
      onOpen={prompt.item ? () => prompts.open(prompt) : undefined}
      onDismiss={() => prompts.dismiss(prompt)}
    />
  );
}
