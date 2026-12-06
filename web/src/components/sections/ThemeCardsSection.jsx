import React from 'react';

export default function ThemeCardsSection({ themes = [], onThemeClick, title }) {
  if (!themes.length) return null;

  return (
    <section className="theme-cards-section" aria-label={title}>
      <h2 className="theme-cards-section__title type-title-large">{title}</h2>
      <div className="theme-cards-grid">
        {themes.map((theme, idx) => {
          const hue1 = (idx * 13) % 360;
          const hue2 = (hue1 + 60) % 360;
          const background = `linear-gradient(135deg, hsl(${hue1}, 50%, 40%) 0%, hsl(${hue2}, 50%, 30%) 100%)`;
          return (
            <button
              key={theme.id}
              type="button"
              className="theme-card type-title-medium selectable-pulse"
              style={{ background }}
              data-focusable="true"
              data-focus-zone="content"
              onClick={() => onThemeClick?.(theme)}
            >
              {theme.name}
            </button>
          );
        })}
      </div>
    </section>
  );
}
