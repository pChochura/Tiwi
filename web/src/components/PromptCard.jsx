import React, { memo, useCallback, useEffect, useRef } from 'react';
import { backdropImageProps } from '../data/api/imageUrls.js';
import { t } from '../i18n/index.js';
import { IconClose } from './Icons.jsx';
import TiwiButton from './TiwiButton.jsx';

/** Space kept between the navigation bar and a focused prompt, in px. */
const NAV_GAP = 24;

/**
 * Scrolls the page so [section] starts below the navigation bar. Focus moves scroll only the
 * focused button into view, which can leave the question under the bar.
 */
function keepBelowNavBar(section) {
  const clearance =
    parseFloat(
      getComputedStyle(document.documentElement).getPropertyValue('--nav-top-clearance'),
    ) || 0;
  const top = section.getBoundingClientRect().top;
  const minTop = clearance + NAV_GAP;
  if (top < minTop) window.scrollBy({ top: top - minTop, behavior: 'auto' });
}

/**
 * Focuses what took the place of a dismissed prompt: the element now right after the one that
 * preceded it (the next prompt or the next row), on its first focusable item.
 */
function focusReplacement({ parent, index, anchor }) {
  const active = document.activeElement;
  if (!parent.isConnected || (active && active !== document.body && active.isConnected)) return;
  // The element before the card tells where the replacement is, even when siblings above went too.
  const replacement =
    (anchor?.isConnected && anchor.parentElement === parent ? anchor.nextElementSibling : null) ||
    parent.children[index] ||
    parent.children[index - 1];
  const target =
    replacement?.querySelector?.('[data-prompt-default="true"]') ||
    replacement?.querySelector?.('[data-focusable="true"]');
  target?.focus();
}

/**
 * A question about one title, shown above its card. The card sits on a blurred copy of the
 * title's image, with the horizontal image on the left; title, short description and a row of
 * text buttons on the right.
 *
 * `centered` (Surprise me): the question is inside the card, centered with the description and
 * the button, on a blurred mashup of `backgroundUrls`. A card without background images has no
 * background. A close button in the top right corner (`onDismiss`) hides the card in its spot;
 * it comes after the action buttons in the focus group, so Right from the last one reaches it,
 * while Up and Down skip it.
 * The first button is the one focus reaches first. An optional third (tertiary) button follows
 * the second one, before the close button.
 */
function PromptCard({
  id,
  title,
  subtitle = '',
  description = '',
  imageUrl = '',
  backgroundUrls = [],
  centered = false,
  primaryLabel,
  primaryIcon = null,
  secondaryLabel = null,
  secondaryIcon = null,
  tertiaryLabel = null,
  tertiaryIcon = null,
  isBusy = false,
  isSecondaryBusy = false,
  isTertiaryBusy = false,
  onPrimary,
  onSecondary,
  onTertiary,
  onOpen,
  onDismiss,
}) {
  const focusGroup = `prompt_${id}`;
  const hasBackground = backgroundUrls.length > 0;
  // Where this card sits while it has focus, so focus can move to its replacement when it goes.
  const focusSlot = useRef(null);
  const handleFocus = useCallback((e) => {
    const section = e.currentTarget;
    const parent = section.parentElement;
    focusSlot.current = parent
      ? {
          parent,
          index: [...parent.children].indexOf(section),
          anchor: section.previousElementSibling,
        }
      : null;
    keepBelowNavBar(section);
  }, []);
  const handleBlur = useCallback((e) => {
    if (!e.currentTarget.contains(e.relatedTarget)) focusSlot.current = null;
  }, []);
  useEffect(
    () => () => {
      const slot = focusSlot.current;
      if (slot) requestAnimationFrame(() => focusReplacement(slot));
    },
    [],
  );
  const question = (
    <h2 className="prompt__question type-headline-large" data-prompt-question="true">
      {title}
    </h2>
  );
  return (
    <section className="prompt" data-prompt-id={id} onFocus={handleFocus} onBlur={handleBlur}>
      {!centered && question}
      <div
        className={[
          'prompt-card',
          hasBackground ? 'prompt-card--backdrop' : '',
          centered ? 'prompt-card--centered' : '',
        ]
          .filter(Boolean)
          .join(' ')}
      >
        {hasBackground && (
          <div className="prompt-card__blur" aria-hidden="true">
            {backgroundUrls.map((url) => (
              <div
                key={url}
                className="prompt-card__blur-tile"
                style={{ backgroundImage: `url("${url}")` }}
              />
            ))}
          </div>
        )}
        {imageUrl && (
          <div
            className={`prompt-card__image${onOpen ? ' prompt-card__image--clickable' : ''}`}
            onClick={onOpen}
            aria-hidden="true"
          >
            <img
              src={imageUrl}
              alt=""
              className="prompt-card__img"
              {...backdropImageProps(imageUrl)}
            />
          </div>
        )}
        <div className="prompt-card__body">
          {centered && question}
          {subtitle && <p className="prompt-card__subtitle type-title-medium">{subtitle}</p>}
          {description && <p className="prompt-card__desc type-body-large">{description}</p>}
          <div className="prompt-card__actions">
            <TiwiButton
              text={primaryLabel}
              icon={primaryIcon}
              onClick={onPrimary}
              isLoading={isBusy}
              focusKey={`${focusGroup}_primary`}
              focusGroup={focusGroup}
              data-prompt-default="true"
            />
            {secondaryLabel && (
              <TiwiButton
                text={secondaryLabel}
                icon={secondaryIcon}
                variant="secondary"
                onClick={onSecondary}
                isLoading={isSecondaryBusy}
                focusKey={`${focusGroup}_secondary`}
                focusGroup={focusGroup}
              />
            )}
            {tertiaryLabel && (
              <TiwiButton
                text={tertiaryLabel}
                icon={tertiaryIcon}
                variant="secondary"
                onClick={onTertiary}
                isLoading={isTertiaryBusy}
                focusKey={`${focusGroup}_tertiary`}
                focusGroup={focusGroup}
              />
            )}
          </div>
        </div>
        {onDismiss && (
          <button
            type="button"
            className="prompt-card__dismiss selectable-pulse"
            onClick={onDismiss}
            aria-label={t('home_prompt_dismiss')}
            data-tooltip={t('home_prompt_dismiss')}
            data-focusable="true"
            data-focus-key={`${focusGroup}_dismiss`}
            data-focus-zone="content"
            data-focus-group={focusGroup}
            data-focus-horizontal-only="true"
          >
            <IconClose size={18} />
          </button>
        )}
      </div>
    </section>
  );
}

export default memo(PromptCard);
