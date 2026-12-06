const POLISH_KEYWORD_LABELS = {
  387: 'Kalifornia',
  818: 'Na podstawie powieści',
  1585: 'Wąż',
  3986: 'Pająk',
  6149: 'Policja',
  9663: 'Kontynuacja',
  9882: 'Kosmos',
  1721: 'Walka',
  3289: 'Łotr',
  10051: 'Napad',
  11477: 'Antropomorfizacja',
  12670: 'Los Angeles, Kalifornia',
  13027: 'Ślub',
  156039: 'Stacja kosmiczna',
  157210: 'Wrobiony w przestępstwo',
  236159: 'Wrestling',
  278823: 'Animacja 3D',
  288816: 'Lekki ton',
  325832: 'Radosny',
  381930: 'Styl anime',
  9362: 'Sensei',
};

export function sentenceCaseKeywordName(name) {
  const trimmed = String(name || '').trim();
  if (!trimmed) return '';
  const lower = trimmed.toLocaleLowerCase();
  const result = lower.replace(/^[a-z0-9]/, (char) => char.toLocaleUpperCase());
  return result.replace(/\b3d\b/gi, '3D');
}

export function localizeKeywordName(id, name, isPolish) {
  if (isPolish) {
    return sentenceCaseKeywordName(POLISH_KEYWORD_LABELS[Number(id)] || name);
  }
  return sentenceCaseKeywordName(name);
}
