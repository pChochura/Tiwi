const TMDB_IMAGE_RE = /^(https:\/\/image\.tmdb\.org\/t\/p\/)w\d+(\/.+)$/;

function build(url, widths, sizes) {
  const m = typeof url === 'string' ? TMDB_IMAGE_RE.exec(url) : null;
  if (!m) return {};
  return {
    srcSet: widths.map((w) => `${m[1]}w${w}${m[2]} ${w}w`).join(', '),
    sizes,
  };
}

/** srcSet/sizes so narrow viewports download w342 posters instead of w500. */
export function posterImageProps(url) {
  return build(url, [342, 500], '(max-width: 700px) 342px, 500px');
}

/** srcSet/sizes so narrow viewports download w780 backdrops instead of w1280. */
export function backdropImageProps(url) {
  return build(url, [780, 1280], '(max-width: 900px) 780px, 1280px');
}
