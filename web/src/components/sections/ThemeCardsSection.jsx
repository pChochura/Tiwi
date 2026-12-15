import React from 'react';

/** The themes of a title as one horizontal row of translucent pill buttons. */
export default function ThemeCardsSection({ themes = [], onThemeClick, title }) {
  if (!themes.length) return null;

  return (
    <section className="theme-cards-section" aria-label={title}>
      <h2 className="theme-cards-section__title type-title-large">{title}</h2>
      <div className="theme-pills horizontal-bleed">
        {themes.map((theme) => (
          <button
            key={theme.id}
            type="button"
            className="theme-pill type-title-medium selectable-pulse"
            data-focusable="true"
            data-focus-zone="content"
            data-focus-group="theme_pills"
            data-focus-key={`theme_pill_${theme.id}`}
            onClick={() => onThemeClick?.(theme)}
          >
            {theme.name}
          </button>
        ))}
      </div>
    </section>
  );
}
