import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { t } from '../i18n/index.js';
import TiwiButton from './TiwiButton.jsx';
import TiwiIconButton from './TiwiIconButton.jsx';
import { IconBack, IconCheck, IconClose, IconDelete, IconFlag, IconMoreVert, IconSwap } from './Icons.jsx';
import { renderMenuIcon } from './menuIcons.jsx';
import {
  isHandlingPopstate,
  popAllOverlayHistoryByUI,
  popOverlayHistoryByUI,
  pushOverlayHistoryState,
} from './overlayHistoryManager.js';

// The element the user pressed last, so the quick actions can open right next to it
let lastPressTarget = null;
let lastPressAt = 0;
if (typeof document !== 'undefined') {
  const remember = (e) => {
    lastPressTarget = e.target instanceof Element ? e.target : null;
    lastPressAt = Date.now();
  };
  document.addEventListener('pointerdown', remember, true);
  document.addEventListener('contextmenu', remember, true);
}

const QUICK_GAP = 16;
const QUICK_MARGIN = 8;

function findAnchorElement() {
  const pressed = Date.now() - lastPressAt < 1500 ? lastPressTarget : null;
  const candidate =
    pressed?.closest?.('[data-focusable="true"], a, button, [role="button"]') ||
    (document.activeElement !== document.body ? document.activeElement : null);
  return candidate && candidate.isConnected ? candidate : null;
}

/** Places a box beside the anchor (right preferred), top aligned and kept inside the viewport. */
function computeQuickPosition(anchor, width, height) {
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  if (!anchor) return null;
  const rect = anchor.getBoundingClientRect();
  if (rect.width === 0 && rect.height === 0) return null;
  let left;
  if (rect.right + QUICK_GAP + width <= vw - QUICK_MARGIN) left = rect.right + QUICK_GAP;
  else if (rect.left - QUICK_GAP - width >= QUICK_MARGIN) left = rect.left - QUICK_GAP - width;
  else left = rect.left + rect.width / 2 - width / 2;
  left = Math.max(QUICK_MARGIN, Math.min(left, vw - width - QUICK_MARGIN));
  const top = Math.max(QUICK_MARGIN, Math.min(rect.top, vh - height - QUICK_MARGIN));
  return { left, top };
}

function findMenuPath(items, targetId) {
  if (!targetId || !Array.isArray(items)) return null;
  for (const item of items) {
    if (item.type === 'nested') {
      if (item.id === targetId) return [item];
      const sub = findMenuPath(item.items, targetId);
      if (sub) return [item, ...sub];
    } else if (item.type === 'reorderable' && Array.isArray(item.trailingButtons)) {
      for (const tb of item.trailingButtons) {
        if (tb.type === 'nested') {
          if (tb.id === targetId) return [{ id: tb.id, title: item.label, items: tb.items }];
          const sub = findMenuPath(tb.items, targetId);
          if (sub) return [{ id: tb.id, title: item.label, items: tb.items }, ...sub];
        }
      }
    }
  }
  return null;
}

function findNestedContainer(items, id, label) {
  if (!Array.isArray(items)) return null;
  for (const item of items) {
    if (item.type === 'nested' && ((id && item.id === id) || item.label === label)) {
      return { id: item.id, title: item.label, items: item.items };
    }
    if (item.type === 'reorderable' && Array.isArray(item.trailingButtons)) {
      for (const tb of item.trailingButtons) {
        if (tb.type === 'nested' && ((id && tb.id === id) || item.label === label)) {
          return { id: tb.id, title: item.label, items: tb.items };
        }
      }
    }
  }
  return null;
}

export default function TiwiOverlayMenu({ menuData, onClose, onResetInactivity }) {
  const [stack, setStack] = useState([]);
  const [slideDir, setSlideDir] = useState(1);
  const [reorderingId, setReorderingId] = useState(null);
  const listRef = useRef(null);
  const prevTitleRef = useRef(null);
  const historyPushedCountRef = useRef(0);
  const popBackRef = useRef(null);
  const quickRef = useRef(null);
  const quickPanelRef = useRef(null);
  const anchorRef = useRef(null);
  const [quickPos, setQuickPos] = useState(null);

  // With quick actions the menu opens as a compact icon row; "More" reveals the full list
  const quickActions = menuData?.quickActions || [];
  const [isQuickDismissed, setIsQuickDismissed] = useState(false);
  useEffect(() => {
    setIsQuickDismissed(false);
  }, [menuData ? menuData.title || true : null]);
  const showQuick = quickActions.length > 0 && !isQuickDismissed;

  // Remember what was pressed before the menu steals the focus
  const menuKey = menuData ? menuData.title || true : null;
  useLayoutEffect(() => {
    anchorRef.current = menuData ? findAnchorElement() : null;
  }, [menuKey]);

  useLayoutEffect(() => {
    if (!showQuick || !quickPanelRef.current) {
      setQuickPos(null);
      return undefined;
    }
    const place = () => {
      const panel = quickPanelRef.current;
      if (!panel) return;
      setQuickPos(computeQuickPosition(anchorRef.current, panel.offsetWidth, panel.offsetHeight));
    };
    place();
    window.addEventListener('resize', place);
    return () => window.removeEventListener('resize', place);
  }, [showQuick, menuKey, quickActions.length]);

  // Re-render if fullscreen mode changes so portal target syncs
  const [, setFullscreenTick] = useState(0);
  useEffect(() => {
    const onFsChange = () => setFullscreenTick((t) => t + 1);
    document.addEventListener('fullscreenchange', onFsChange);
    document.addEventListener('webkitfullscreenchange', onFsChange);
    return () => {
      document.removeEventListener('fullscreenchange', onFsChange);
      document.removeEventListener('webkitfullscreenchange', onFsChange);
    };
  }, []);

  // Lock background scrolling and prevent interaction when overlay is open
  useEffect(() => {
    if (!menuData) return undefined;
    document.body.classList.add('has-overlay-open');
    return () => {
      document.body.classList.remove('has-overlay-open');
    };
  }, [Boolean(menuData)]);

  const handleClose = useCallback(() => {
    if (!isHandlingPopstate() && historyPushedCountRef.current > 0) {
      popAllOverlayHistoryByUI();
      historyPushedCountRef.current = 0;
    }
    onClose?.();
  }, [onClose]);

  const popBack = useCallback(() => {
    setReorderingId(null);
    if (!isHandlingPopstate() && historyPushedCountRef.current > 0) {
      historyPushedCountRef.current -= 1;
      popOverlayHistoryByUI(1);
    }
    if (stack.length <= 1) {
      onClose?.();
      return;
    }
    setSlideDir(-1);
    setStack((prev) => prev.slice(0, -1));
  }, [stack.length, onClose]);

  popBackRef.current = popBack;

  const pushSubmenu = useCallback((id, title, items) => {
    setReorderingId(null);
    setSlideDir(1);
    setStack((prev) => [...prev, { id, title, items: items || [] }]);
    pushOverlayHistoryState(() => popBackRef.current?.());
    historyPushedCountRef.current += 1;
  }, []);

  // Sync initial overlay history entry when menuData opens
  useEffect(() => {
    if (!menuData) {
      if (!isHandlingPopstate() && historyPushedCountRef.current > 0) {
        popAllOverlayHistoryByUI();
      }
      historyPushedCountRef.current = 0;
      return undefined;
    }

    if (historyPushedCountRef.current === 0) {
      pushOverlayHistoryState(() => popBackRef.current?.());
      historyPushedCountRef.current = 1;
    }

    return () => {
      if (!isHandlingPopstate() && historyPushedCountRef.current > 0) {
        popAllOverlayHistoryByUI();
        historyPushedCountRef.current = 0;
      }
    };
  }, [menuData ? menuData.title || true : null]);

  // Initialize or reconcile stack whenever menuData changes
  useEffect(() => {
    if (!menuData) {
      setStack([]);
      prevTitleRef.current = null;
      return;
    }

    setStack((prevStack) => {
      const rootEntry = {
        id: 'root',
        title: menuData.title,
        items: menuData.items || [],
      };

      // First open or root menu title changed
      if (prevStack.length === 0 || prevTitleRef.current !== menuData.title) {
        prevTitleRef.current = menuData.title;
        if (menuData.initialMenuId) {
          const path = findMenuPath(menuData.items || [], menuData.initialMenuId);
          if (path && path.length > 0) {
            return [
              rootEntry,
              ...path.map((node) => ({
                id: node.id,
                title: node.title || node.label,
                items: node.items || [],
              })),
            ];
          }
        }
        return [rootEntry];
      }

      // Live reconciliation of open stack levels
      const nextStack = [rootEntry];
      let currentItems = rootEntry.items;
      for (let i = 1; i < prevStack.length; i++) {
        const level = prevStack[i];
        const found = findNestedContainer(currentItems, level.id, level.title);
        if (!found) break;
        nextStack.push(found);
        currentItems = found.items;
      }
      return nextStack;
    });
  }, [menuData]);

  const currentLevel = stack[stack.length - 1] || null;
  const isRootMenu = stack.length <= 1;

  // Auto-focus first clickable item on open / push / pop
  useEffect(() => {
    if (!currentLevel) return undefined;
    const timer = setTimeout(() => {
      const container = showQuick ? quickRef.current : listRef.current;
      const first = container?.querySelector('[data-focusable="true"]');
      first?.focus();
    }, 60);
    return () => clearTimeout(timer);
  }, [stack.length, currentLevel?.id, currentLevel?.title, showQuick]);

  // Handle Escape / Backspace inside drawer
  useEffect(() => {
    if (!menuData) return undefined;
    const onKeyDown = (e) => {
      onResetInactivity?.();
      if (e.key === 'Escape' || (e.key === 'Backspace' && document.activeElement?.tagName !== 'INPUT')) {
        e.preventDefault();
        e.stopPropagation();
        if (reorderingId) {
          setReorderingId(null);
        } else {
          popBack();
        }
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [menuData, popBack, reorderingId, onResetInactivity]);

  const scope = useMemo(() => ({ popBack }), [popBack]);

  if (!menuData || !currentLevel) return null;

  const quickModal = showQuick ? (
    <div
      className="overlay-backdrop overlay-backdrop--center"
      onClick={(e) => {
        onResetInactivity?.();
        if (e.target === e.currentTarget) handleClose();
      }}
      onPointerMove={() => onResetInactivity?.()}
    >
      <div
        ref={quickPanelRef}
        className="overlay-quick"
        role="dialog"
        aria-modal="true"
        aria-label={currentLevel.title}
        style={quickPos ? { position: 'fixed', left: quickPos.left, top: quickPos.top } : undefined}
      >
        <h2 className="overlay-quick__title type-title-medium">{currentLevel.title}</h2>
        <div ref={quickRef} className="overlay-quick__list">
          {quickActions.map((action) => (
            <button
              key={action.id}
              type="button"
              data-focusable="true"
              data-focus-zone="overlay"
              className="overlay-quick__action selectable-pulse"
              onClick={() => action.onClick?.()}
            >
              <span className="overlay-quick__icon">{renderMenuIcon(action.icon, 24)}</span>
              <span className="overlay-quick__label type-label-large">{action.label}</span>
            </button>
          ))}
          <button
            type="button"
            data-focusable="true"
            data-focus-zone="overlay"
            className="overlay-quick__action overlay-quick__action--secondary selectable-pulse"
            onClick={() => setIsQuickDismissed(true)}
          >
            <span className="overlay-quick__icon">{renderMenuIcon('more', 24)}</span>
            <span className="overlay-quick__label type-label-large">{t('common_more_options')}</span>
          </button>
        </div>
      </div>
    </div>
  ) : null;

  const modal = quickModal || (
    <div
      className="overlay-backdrop"
      onClick={(e) => {
        onResetInactivity?.();
        if (e.target === e.currentTarget) handleClose();
      }}
      onTouchMove={(e) => {
        if (e.target === e.currentTarget) {
          e.preventDefault();
        }
      }}
      onWheel={(e) => {
        if (e.target === e.currentTarget) {
          e.preventDefault();
        }
      }}
      onPointerMove={() => onResetInactivity?.()}
    >
      <aside className="overlay-drawer" role="dialog" aria-modal="true" aria-label={currentLevel.title}>
        <div className="overlay-title-bar gradient-background-invert">
          <div className="overlay-title-bar__nav">
            {!isRootMenu ? (
              <TiwiButton
                text={t('overlay_menu_back')}
                icon={<IconBack size={18} />}
                onClick={popBack}
                focusZone="overlay"
              />
            ) : (
              <div />
            )}
            <TiwiIconButton
              icon={<IconClose size={20} />}
              ariaLabel={t('overlay_menu_close')}
              onClick={handleClose}
              className="overlay-close-btn"
              focusZone="overlay"
            />
          </div>
          <h2 className="overlay-title-bar__text type-title-large">{currentLevel.title}</h2>
        </div>

        <div
          key={`level_${stack.length}`}
          ref={listRef}
          className={`overlay-list ${
            slideDir >= 0 ? 'overlay-list--slide-forward' : 'overlay-list--slide-back'
          }`}
        >
          {(currentLevel.items || []).map((item, idx) => {
            const key = item.id || `${item.type}_${idx}`;

            if (item.type === 'header') {
              return (
                <div key={key} className="overlay-header type-title-small">
                  {item.label}
                </div>
              );
            }

            if (item.type === 'footer') {
              return (
                <div key={key} className="overlay-footer type-body-small">
                  {item.label}
                </div>
              );
            }

            if (item.type === 'custom') {
              return <React.Fragment key={key}>{item.render()}</React.Fragment>;
            }

            if (item.type === 'button') {
              return (
                <button
                  key={key}
                  type="button"
                  disabled={Boolean(item.disabled)}
                  data-focusable={!item.disabled ? 'true' : 'false'}
                  data-focus-zone="overlay"
                  className={`overlay-item selectable-pulse ${item.disabled ? 'is-disabled' : ''}`}
                  onClick={() => !item.disabled && item.onClick?.(scope)}
                >
                  {item.icon && (
                    <span className="overlay-item__icon">{renderMenuIcon(item.icon)}</span>
                  )}
                  <div className="overlay-item__text">
                    <div className="overlay-item__label type-body-large">{item.label}</div>
                    {item.value && (
                      <div className="overlay-item__sub type-body-small">{item.value}</div>
                    )}
                  </div>
                </button>
              );
            }

            if (item.type === 'option') {
              const optionButton = (
                <button
                  key={key}
                  type="button"
                  role="radio"
                  disabled={Boolean(item.disabled)}
                  aria-checked={Boolean(item.isSelected)}
                  data-focusable={!item.disabled ? 'true' : 'false'}
                  data-focus-zone="overlay"
                  className={`overlay-item selectable-pulse ${item.isSelected ? 'is-selected' : ''} ${item.disabled ? 'is-disabled' : ''}`}
                  onClick={() => !item.disabled && item.onClick?.(scope)}
                >
                  <div className="overlay-item__text">
                    <div className="overlay-item__label type-body-large">{item.label}</div>
                    {item.value && (
                      <div className="overlay-item__sub type-body-small">{item.value}</div>
                    )}
                  </div>
                  <span className={`overlay-radio ${item.isSelected ? 'is-checked' : ''}`} />
                </button>
              );
              if (!item.trailingAction) return optionButton;
              const action = item.trailingAction;
              return (
                <div key={key} className="overlay-reorder-row">
                  {React.cloneElement(optionButton, { key: undefined, style: { flex: 1 } })}
                  <TiwiIconButton
                    variant="transparent"
                    tooltip={action.label}
                    tooltipPosition="below"
                    focusZone="overlay"
                    icon={<IconFlag size={20} />}
                    onClick={() => action.onClick?.()}
                  />
                </div>
              );
            }

            if (item.type === 'nested') {
              return (
                <button
                  key={key}
                  type="button"
                  data-focusable="true"
                  data-focus-zone="overlay"
                  className="overlay-item selectable-pulse"
                  onClick={() => pushSubmenu(item.id, item.label, item.items)}
                >
                  {item.icon && (
                    <span className="overlay-item__icon">{renderMenuIcon(item.icon)}</span>
                  )}
                  <div className="overlay-item__text">
                    <div className="overlay-item__label type-body-large">{item.label}</div>
                  </div>
                  {item.value && (
                    <span className="overlay-item__trailing type-body-medium">{item.value}</span>
                  )}
                </button>
              );
            }

            if (item.type === 'reorderable') {
              const isReordering = reorderingId === key;
              return (
                <div key={key} className="overlay-reorder-row">
                  <button
                    type="button"
                    data-focusable="true"
                    data-focus-zone="overlay"
                    className={`overlay-item selectable-pulse ${isReordering ? 'is-selected' : ''}`}
                    style={{ flex: 1 }}
                    onClick={() => setReorderingId(isReordering ? null : key)}
                    onKeyDown={(e) => {
                      if (!isReordering) return;
                      if (e.key === 'ArrowUp') {
                        e.preventDefault();
                        e.stopPropagation();
                        item.onMoveUp?.();
                      } else if (e.key === 'ArrowDown') {
                        e.preventDefault();
                        e.stopPropagation();
                        item.onMoveDown?.();
                      }
                    }}
                  >
                    <div className="overlay-item__text">
                      <div className="overlay-item__label type-body-large">{item.label}</div>
                      {item.value && (
                        <div className="overlay-item__sub type-body-small">{item.value}</div>
                      )}
                    </div>
                    {isReordering && (
                      <span className="overlay-item__trailing">
                        <IconSwap size={18} />
                      </span>
                    )}
                  </button>
                  {(item.trailingButtons || []).map((tb, tbIdx) => (
                    <TiwiIconButton
                      key={tb.id || tbIdx}
                      variant="transparent"
                      tooltip={tb.contentDescription}
                      focusZone="overlay"
                      icon={
                        tb.type === 'toggle' ? (
                          tb.isEnabled ? <IconCheck size={20} /> : <IconDelete size={20} />
                        ) : (
                          <IconMoreVert size={20} />
                        )
                      }
                      onClick={() => {
                        if (tb.type === 'toggle') tb.onToggle?.();
                        else pushSubmenu(tb.id, item.label, tb.items);
                      }}
                    />
                  ))}
                </div>
              );
            }

            return null;
          })}
        </div>
      </aside>
    </div>
  );

  if (typeof document !== 'undefined' && document.body) {
    const portalTarget =
      document.fullscreenElement ||
      document.webkitFullscreenElement ||
      document.body;
    return createPortal(modal, portalTarget);
  }

  return modal;
}
