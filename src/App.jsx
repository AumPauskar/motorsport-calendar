import React, { createContext, useContext, useEffect, useMemo, useRef, useState } from 'react';
import {
  Button,
  Card,
  Chip,
  Drawer,
  EmptyState,
  Modal,
} from '@heroui/react';
import {
  ArrowUp,
  ArrowUpRight,
  CalendarDays,
  CalendarPlus,
  ChevronDown,
  Globe,
  Menu,
  Monitor,
  Moon,
  Settings,
  Sun,
  X,
} from 'lucide-react';
const seasonModules = import.meta.glob('../data/*.json', { eager: true, import: 'default' });
const raceData = Object.fromEntries(
  Object.entries(seasonModules)
    .map(([path, season]) => [path.split('/').pop().replace(/\.json$/i, ''), season])
    .filter(([year]) => /^\d{4}$/.test(year))
);
import './styles.css';
import SettingsPageView, { StyledDropdown } from './SettingsPage.jsx';
import ThisWeek, { getAllWeekSessions, ScreenshotButton } from './ThisWeek.jsx';
import {
  formatDuration,
  getLiveSessions,
  getNextSession,
  getSessionDuration,
  isSessionElapsed,
  isSessionLive,
} from './utils/schedule.js';

const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'Local time';
const formatOrNull = (formatter, value) => (value ? formatter.format(value) : 'null');
const DisplaySettingsContext = createContext(null);
const useDisplaySettings = () => useContext(DisplaySettingsContext);
const defaultSettings = {
  landingPage: 'calendar',
  dateTimeFormat: 'auto',
  dateStyle: 'dmy',
  timeStyle: '12',
  timezoneMode: 'auto',
  manualTimezone: timezone,
};

function loadSettings() {
  try {
    return { ...defaultSettings, ...JSON.parse(localStorage.getItem('beetstop-settings') || '{}') };
  } catch {
    return defaultSettings;
  }
}

function getRoundStartTime(round) {
  if (round.start instanceof Date && !Number.isNaN(round.start.getTime())) {
    return round.start.getTime();
  }
  const mainRace = round.sessions?.find((s) => s.name?.toLowerCase() === 'race');
  if (mainRace?.date instanceof Date && !Number.isNaN(mainRace.date.getTime())) {
    return mainRace.date.getTime();
  }
  const firstDated = round.sessions?.find((s) => s.date instanceof Date && !Number.isNaN(s.date.getTime()));
  if (firstDated?.date instanceof Date && !Number.isNaN(firstDated.date.getTime())) {
    return firstDated.date.getTime();
  }
  return Infinity;
}

function getRounds(data, year, series) {
  const championship = data?.[year]?.[series] ?? {};
  return (championship.rounds ?? [])
    .map((round) => {
      const sessions = Object.entries(round.details ?? {}).map(([name, iso]) => ({
        name,
        date: iso ? new Date(iso) : null,
        iso,
        duration: getSessionDuration(round, name, championship),
      }));
      const datedSessions = sessions.filter((session) => session.date);
      return {
        ...round,
        sessions,
        start: datedSessions[0]?.date ?? null,
        finish: datedSessions.at(-1)?.date ?? null,
      };
    })
    .sort((a, b) => {
      if (series === 'More Racing' || a.category || b.category) {
        const timeA = getRoundStartTime(a);
        const timeB = getRoundStartTime(b);
        if (timeA !== timeB) return timeA - timeB;
      }
      return Number(a.round) - Number(b.round);
    });
}

function isRoundElapsed(round, now) {
  const datedSessions = round.sessions.filter((session) => session.date && !Number.isNaN(session.date.getTime()));
  if (!datedSessions.length) return false;
  const lastSession = datedSessions.reduce((latest, session) => (session.date > latest.date ? session : latest));
  return isSessionElapsed(lastSession, now);
}

function googleCalendarUrl(session, roundName) {
  if (!session?.date) return null;
  const end = Number.isFinite(session.duration)
    ? new Date(session.date.getTime() + session.duration * 60000)
    : new Date(session.date.getTime() + 60 * 60000);
  const dateValue = (date) => date.toISOString().replace(/[-:]/g, '').replace(/\.000Z$/, 'Z');
  const params = new URLSearchParams({
    action: 'TEMPLATE',
    text: `${roundName} — ${session.name.replaceAll('_', ' ')}`,
    dates: `${dateValue(session.date)}/${dateValue(end)}`,
    details: `Motorsport session${formatDuration(session.duration) ? ` · ${formatDuration(session.duration)}` : ''}`,
  });
  return `https://calendar.google.com/calendar/render?${params.toString()}`;
}

export default function App() {
  const [data, setData] = useState(null);
  const [year, setYear] = useState('');
  const [series, setSeries] = useState('');
  const [selectedRound, setSelectedRound] = useState(null);
  const [settings, setSettings] = useState(loadSettings);
  const displaySettings = useMemo(() => {
    const timeZone = settings.timezoneMode === 'manual' ? settings.manualTimezone.trim() : timezone;
    let validTimeZone = timezone;
    try {
      new Intl.DateTimeFormat(undefined, { timeZone }).format();
      validTimeZone = timeZone;
    } catch {
      /* Keep the browser timezone until the entered zone is valid. */
    }
    const dateLocale = settings.dateStyle === 'mdy' ? 'en-US' : settings.dateStyle === 'ymd' ? 'sv-SE' : 'en-GB';
    const manual = settings.dateTimeFormat === 'manual';
    const dateOptions = manual
      ? { weekday: 'short', day: '2-digit', month: '2-digit', year: 'numeric' }
      : { weekday: 'short', month: 'short', day: 'numeric' };
    const rangeOptions = manual
      ? { day: '2-digit', month: '2-digit', year: 'numeric' }
      : { month: 'short', day: 'numeric', year: 'numeric' };
    return {
      timezone: validTimeZone,
      timezoneLabel: validTimeZone.replaceAll('_', ' '),
      timeFormat: new Intl.DateTimeFormat(manual ? dateLocale : undefined, {
        hour: 'numeric',
        minute: '2-digit',
        ...(manual ? { hourCycle: settings.timeStyle === '24' ? 'h23' : 'h12' } : {}),
        timeZone: validTimeZone,
      }),
      fullDateFormat: new Intl.DateTimeFormat(manual ? dateLocale : undefined, {
        ...dateOptions,
        timeZone: validTimeZone,
      }),
      rangeDateFormat: new Intl.DateTimeFormat(manual ? dateLocale : undefined, {
        ...rangeOptions,
        timeZone: validTimeZone,
      }),
      weekdayFormat: new Intl.DateTimeFormat(undefined, { weekday: 'short', timeZone: validTimeZone }),
    };
  }, [settings]);

  const [themeMode, setThemeMode] = useState(() => localStorage.getItem('beetstop-theme') || 'auto');
  const [systemDark, setSystemDark] = useState(() => window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false);
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [now, setNow] = useState(() => new Date());
  const [page, setPage] = useState('calendar');
  const [showScrollTop, setShowScrollTop] = useState(false);
  const [weekOffset, setWeekOffset] = useState(0);
  const [expandedSeries, setExpandedSeries] = useState('');
  const weekCaptureRef = useRef(null);

  useEffect(() => {
    const years = Object.keys(raceData).sort((a, b) => b - a);
    const initialYear = years.includes(String(new Date().getFullYear())) ? String(new Date().getFullYear()) : years[0];
    const seriesNames = Object.keys(raceData[initialYear] ?? {});
    setData(raceData);
    setYear(initialYear);
    setSeries(seriesNames.includes(settings.landingPage) ? settings.landingPage : seriesNames[0] ?? '');
    setPage(settings.landingPage === 'week' ? 'week' : 'calendar');
  }, []);

  useEffect(() => {
    localStorage.setItem('beetstop-settings', JSON.stringify(settings));
  }, [settings]);

  const dark = themeMode === 'dark' || (themeMode === 'auto' && systemDark);
  useEffect(() => {
    const root = document.documentElement;
    root.dataset.theme = dark ? 'dark' : 'light';
    root.classList.toggle('dark', dark);
    root.classList.toggle('light', !dark);
    localStorage.setItem('beetstop-theme', themeMode);
  }, [dark, themeMode]);

  useEffect(() => {
    const media = window.matchMedia?.('(prefers-color-scheme: dark)');
    if (!media) return undefined;
    const update = (event) => setSystemDark(event.matches);
    media.addEventListener?.('change', update);
    return () => media.removeEventListener?.('change', update);
  }, []);

  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    const updateScrollTopVisibility = () => setShowScrollTop(window.scrollY > 320);
    window.addEventListener('scroll', updateScrollTopVisibility, { passive: true });
    updateScrollTopVisibility();
    return () => window.removeEventListener('scroll', updateScrollTopVisibility);
  }, []);

  useEffect(() => {
    const previous = () => setWeekOffset((offset) => Math.max(0, offset - 1));
    const next = () => setWeekOffset((offset) => offset + 1);
    window.addEventListener('beetstop:previous-week', previous);
    window.addEventListener('beetstop:next-week', next);
    return () => {
      window.removeEventListener('beetstop:previous-week', previous);
      window.removeEventListener('beetstop:next-week', next);
    };
  }, []);

  const years = useMemo(() => Object.keys(data ?? {}).sort((a, b) => b - a), [data]);
  const championships = useMemo(() => Object.keys(data?.[year] ?? {}), [data, year]);
  const championshipGroups = useMemo(() => getChampionshipGroups(data?.[year] ?? {}), [data, year]);
  const rounds = useMemo(() => getRounds(data, year, series), [data, year, series]);
  const [selectedMoreRacingCategories, setSelectedMoreRacingCategories] = useState(null);
  useEffect(() => {
    setSelectedMoreRacingCategories(null);
  }, [series, year]);

  const moreRacingCategories = useMemo(() => {
    if (series !== 'More Racing') return [];
    const set = new Set();
    rounds.forEach((r) => {
      if (r.category) set.add(r.category);
    });
    return Array.from(set);
  }, [series, rounds]);

  const isAllMoreRacingSelected =
    selectedMoreRacingCategories === null ||
    (moreRacingCategories.length > 0 && moreRacingCategories.every((cat) => selectedMoreRacingCategories.includes(cat)));

  const activeMoreRacingSet = useMemo(() => {
    if (selectedMoreRacingCategories === null) return new Set(moreRacingCategories);
    return new Set(selectedMoreRacingCategories);
  }, [selectedMoreRacingCategories, moreRacingCategories]);

  const displayedRounds = useMemo(() => {
    if (series !== 'More Racing' || selectedMoreRacingCategories === null) return rounds;
    return rounds.filter((r) => activeMoreRacingSet.has(r.category));
  }, [rounds, series, selectedMoreRacingCategories, activeMoreRacingSet]);

  const handleToggleMoreRacingAll = () => {
    setSelectedMoreRacingCategories(isAllMoreRacingSelected ? [] : null);
  };

  const handleToggleMoreRacingCategory = (cat) => {
    if (isAllMoreRacingSelected) {
      setSelectedMoreRacingCategories([cat]);
      return;
    }
    const current = new Set(activeMoreRacingSet);
    if (current.has(cat)) current.delete(cat);
    else current.add(cat);
    if (moreRacingCategories.length > 0 && moreRacingCategories.every((c) => current.has(c))) {
      setSelectedMoreRacingCategories(null);
    } else {
      setSelectedMoreRacingCategories(Array.from(current));
    }
  };

  const activeRounds = useMemo(() => displayedRounds.filter((round) => !isRoundElapsed(round, now)), [displayedRounds, now]);
  const elapsedRounds = useMemo(() => displayedRounds.filter((round) => isRoundElapsed(round, now)), [displayedRounds, now]);
  const seriesSessions = useMemo(
    () => rounds.flatMap((round) => round.sessions.map((session) => ({ ...session, round }))),
    [rounds]
  );
  const nonCancelledSeriesSessions = useMemo(
    () => seriesSessions.filter((s) => s.round?.status?.toLowerCase() !== 'cancelled'),
    [seriesSessions]
  );
  const liveSeriesSessions = useMemo(() => getLiveSessions(nonCancelledSeriesSessions, now), [nonCancelledSeriesSessions, now]);
  const nextSession = useMemo(() => getNextSession(nonCancelledSeriesSessions, now), [nonCancelledSeriesSessions, now]);
  const weekSessions = useMemo(() => getAllWeekSessions(data, year, now, weekOffset), [data, year, now, weekOffset]);

  const weekendChampionships = useMemo(() => {
    const map = new Map();
    weekSessions.forEach((session) => {
      if (!map.has(session.series)) map.set(session.series, { name: session.series, count: 0 });
      map.get(session.series).count += 1;
    });
    return Array.from(map.values());
  }, [weekSessions]);

  const [selectedWeekSeries, setSelectedWeekSeries] = useState(null);
  useEffect(() => {
    setSelectedWeekSeries(null);
  }, [weekOffset, year]);

  const isAllSelected =
    selectedWeekSeries === null ||
    (weekendChampionships.length > 0 && weekendChampionships.every((champ) => selectedWeekSeries.includes(champ.name)));

  const activeSelectedSet = useMemo(() => {
    if (selectedWeekSeries === null) return new Set(weekendChampionships.map((champ) => champ.name));
    return new Set(selectedWeekSeries);
  }, [selectedWeekSeries, weekendChampionships]);

  const filteredWeekSessions = useMemo(() => {
    if (selectedWeekSeries === null) return weekSessions;
    const set = new Set(selectedWeekSeries);
    return weekSessions.filter((session) => set.has(session.series));
  }, [weekSessions, selectedWeekSeries]);

  const nonCancelledWeekSessions = useMemo(
    () => filteredWeekSessions.filter((s) => s.round?.status?.toLowerCase() !== 'cancelled'),
    [filteredWeekSessions]
  );

  const handleToggleAll = () => {
    setSelectedWeekSeries(isAllSelected ? [] : null);
  };

  const handleToggleSeries = (seriesName) => {
    if (isAllSelected) {
      setSelectedWeekSeries([seriesName]);
      return;
    }
    const current = new Set(activeSelectedSet);
    if (current.has(seriesName)) current.delete(seriesName);
    else current.add(seriesName);
    if (weekendChampionships.length > 0 && weekendChampionships.every((champ) => current.has(champ.name))) {
      setSelectedWeekSeries(null);
    } else {
      setSelectedWeekSeries(Array.from(current));
    }
  };

  function changeYear(nextYear) {
    setYear(nextYear);
    setSeries(Object.keys(data?.[nextYear] ?? {})[0] ?? '');
    setSelectedRound(null);
  }

  function selectLandingPage(landingPage) {
    setSettings((current) => ({ ...current, landingPage }));
  }

  function goToRound(round) {
    if (round?.status?.toLowerCase() === 'cancelled') return;
    if (round.sessions) {
      setSelectedRound(round);
      return;
    }
    const sessions = Object.entries(round.details ?? {}).map(([name, iso]) => ({
      name,
      date: iso ? new Date(iso) : null,
      iso,
      duration: getSessionDuration(round, name, round.championship),
    }));
    const datedSessions = sessions
      .filter((session) => session.date && !Number.isNaN(session.date.getTime()))
      .sort((a, b) => a.date - b.date);
    setSelectedRound({ ...round, sessions, start: datedSessions[0]?.date ?? null, finish: datedSessions.at(-1)?.date ?? null });
  }

  if (!data) {
    return (
      <div className="loading-screen">
        Loading race data<span>•</span>
      </div>
    );
  }

  const sidebarContent = (showClose = false) => (
    <div className="sidebar-inner">
      <div className="brand-row">
        <a className="brand" href="/">
          <span className="brand-mark">B</span>
          <span>🅱️eetstop</span>
        </a>
        {showClose && (
          <Button
            className="sidebar-close-btn"
            size="sm"
            isIconOnly
            variant="ghost"
            onPress={() => setSidebarOpen(false)}
            aria-label="Close menu"
          >
            <X size={18} strokeWidth={2.25} aria-hidden="true" />
          </Button>
        )}
      </div>

      <div className="sidebar-scroll">
        <div className="sidebar-section">
          <p className="eyebrow">Season</p>
          <StyledDropdown
            id={showClose ? 'season-mobile' : 'season'}
            label="Select season"
            value={year}
            options={years.map((item) => ({
              value: item,
              label: `${item} season`,
              description: 'Championship calendar',
            }))}
            onChange={changeYear}
          />
        </div>

        <div className="sidebar-section">
          <Button
            className={`nav-item-btn ${page === 'week' ? 'is-active' : ''}`}
            onPress={() => {
              setPage('week');
              setWeekOffset(0);
              setSidebarOpen(false);
            }}
          >
            <span className="series-logo">
              <CalendarDays size={14} strokeWidth={2.1} aria-hidden="true" />
            </span>
            <span className="nav-item-label">This week</span>
          </Button>
        </div>

        <div className="sidebar-section">
          <div className="section-heading">
            <p className="eyebrow">Championships</p>
            <Chip size="sm" className="sidebar-count-chip">{championships.length}</Chip>
          </div>
          <ChampionshipList
            groups={championshipGroups}
            page={page}
            series={series}
            expandedSeries={expandedSeries}
            setExpandedSeries={setExpandedSeries}
            onSelect={(item) => {
              setSeries(item);
              setPage('calendar');
              setSelectedRound(null);
              setSidebarOpen(false);
            }}
          />
        </div>

        <div className="sidebar-section">
          <Button
            className={`nav-item-btn ${page === 'settings' ? 'is-active' : ''}`}
            onPress={() => {
              setPage('settings');
              setSidebarOpen(false);
            }}
          >
            <span className="series-logo">
              <Settings size={14} strokeWidth={2.1} aria-hidden="true" />
            </span>
            <span className="nav-item-label">Settings</span>
          </Button>
        </div>

        <div className="sidebar-note">
          <span className="note-icon" aria-hidden="true">
            <Globe size={14} strokeWidth={2} />
          </span>
          <div>
            <strong>Displayed timezone</strong>
            <p>{displaySettings.timezoneLabel}</p>
          </div>
        </div>
      </div>

      <div className="sidebar-footer">
        <span>Race calendar</span>
        <span className="live-dot" />
      </div>
    </div>
  );

  const weekLiveSessions = getLiveSessions(nonCancelledWeekSessions, now);
  const weekBannerSessions = weekLiveSessions.length
    ? weekLiveSessions
    : (() => {
        const next = getNextSession(nonCancelledWeekSessions, now);
        return next ? [next] : [];
      })();

  return (
    <DisplaySettingsContext.Provider value={displaySettings}>
      <div className="app-shell">
        <div className="ambient-bg" aria-hidden="true" />

        {/* Desktop Glass Sidebar */}
        <aside className="glass-sidebar">{sidebarContent(false)}</aside>

        {/* Mobile HeroUI Drawer */}
        <Drawer.Backdrop isOpen={sidebarOpen} onOpenChange={setSidebarOpen} variant="blur">
          <Drawer.Content placement="left">
            <Drawer.Dialog className="mobile-drawer-dialog">{sidebarContent(true)}</Drawer.Dialog>
          </Drawer.Content>
        </Drawer.Backdrop>

        <main className="main-content">
          <header className="glass-topbar">
            <div className="topbar-left">
              <Button
                className="menu-toggle-btn"
                size="sm"
                isIconOnly
                variant="outline"
                onPress={() => setSidebarOpen(true)}
                aria-label="Open menu"
              >
                <Menu size={18} strokeWidth={2.1} aria-hidden="true" />
              </Button>

              <div className="breadcrumb-text">
                {page === 'week' ? (
                  <strong>This week</strong>
                ) : page === 'settings' ? (
                  <strong>Settings</strong>
                ) : (
                  <>
                    <span>Calendar</span>
                    <span className="breadcrumb-slash">/</span>
                    <strong>{series}</strong>
                  </>
                )}
              </div>
            </div>

            <div className="theme-segment" role="group" aria-label="Theme mode">
              <Button
                size="sm"
                isIconOnly
                className={`theme-segment-btn ${themeMode === 'light' ? 'is-active' : ''}`}
                onPress={() => setThemeMode('light')}
                aria-label="Light theme"
                aria-pressed={themeMode === 'light'}
              >
                <Sun size={13} strokeWidth={2.2} aria-hidden="true" />
              </Button>
              <Button
                size="sm"
                isIconOnly
                className={`theme-segment-btn ${themeMode === 'auto' ? 'is-active' : ''}`}
                onPress={() => setThemeMode('auto')}
                aria-label="Auto theme"
                aria-pressed={themeMode === 'auto'}
              >
                <Monitor size={13} strokeWidth={2.2} aria-hidden="true" />
              </Button>
              <Button
                size="sm"
                isIconOnly
                className={`theme-segment-btn ${themeMode === 'dark' ? 'is-active' : ''}`}
                onPress={() => setThemeMode('dark')}
                aria-label="Dark theme"
                aria-pressed={themeMode === 'dark'}
              >
                <Moon size={13} strokeWidth={2.2} aria-hidden="true" />
              </Button>
            </div>
          </header>

          <div className="content-wrap">
            {page === 'settings' ? (
              <SettingsPageView
                settings={settings}
                setSettings={setSettings}
                championships={championships}
                onLandingPage={selectLandingPage}
                timezoneLabel={displaySettings.timezoneLabel}
              />
            ) : page === 'calendar' ? (
              <>
                <NextEventBanner
                  sessions={liveSeriesSessions.length ? liveSeriesSessions : nextSession ? [nextSession] : []}
                  now={now}
                  onClick={goToRound}
                />

                <section className="page-heading">
                  <div>
                    <p className="eyebrow accent">
                      Race calendar <span className="heading-rule" />
                    </p>
                    <h1>
                      {series} <span>{year}</span>
                    </h1>
                    <p className="subheading">
                      {series === 'More Racing' && moreRacingCategories.length > 0
                        ? `${rounds.length} races across ${moreRacingCategories.length} categories · Times shown in ${displaySettings.timezoneLabel}`
                        : `${rounds.length} race weekends · Times shown in ${displaySettings.timezoneLabel}`}
                    </p>
                  </div>
                </section>

                {series === 'More Racing' && moreRacingCategories.length > 0 && (
                  <div className="category-filter-bar">
                    <Button
                      size="sm"
                      className={`filter-pill-btn ${isAllMoreRacingSelected ? 'is-active' : ''}`}
                      onPress={handleToggleMoreRacingAll}
                    >
                      <span>All categories</span>
                      <span className="pill-count">{rounds.length}</span>
                    </Button>
                    {moreRacingCategories.map((cat) => {
                      const isSelected = !isAllMoreRacingSelected && activeMoreRacingSet.has(cat);
                      const count = rounds.filter((r) => r.category === cat).length;
                      return (
                        <Button
                          key={cat}
                          size="sm"
                          className={`filter-pill-btn ${isSelected ? 'is-active' : ''}`}
                          onPress={() => handleToggleMoreRacingCategory(cat)}
                        >
                          <span>{cat}</span>
                          <span className="pill-count">{count}</span>
                        </Button>
                      );
                    })}
                  </div>
                )}

                <RaceWeekendSection
                  title="Race weekends"
                  rounds={activeRounds}
                  onSelect={setSelectedRound}
                  emptyMessage="No upcoming race weekends"
                />

                {elapsedRounds.length > 0 && (
                  <RaceWeekendSection
                    title="Elapsed race weekends"
                    rounds={elapsedRounds}
                    onSelect={setSelectedRound}
                    elapsed
                  />
                )}
              </>
            ) : (
              <>
                <NextEventBanner sessions={weekBannerSessions} now={now} onClick={goToRound} />
                <ThisWeek
                  displaySettings={displaySettings}
                  captureRef={weekCaptureRef}
                  sessions={filteredWeekSessions}
                  totalWeekSessions={weekSessions.length}
                  now={now}
                  weekOffset={weekOffset}
                  weekendChampionships={weekendChampionships}
                  isAllSelected={isAllSelected}
                  activeSelectedSet={activeSelectedSet}
                  onToggleAll={handleToggleAll}
                  onToggleSeries={handleToggleSeries}
                  onClick={goToRound}
                />
              </>
            )}
          </div>
        </main>

        <RaceDetailsModal round={selectedRound} now={now} onClose={() => setSelectedRound(null)} />

        {showScrollTop && (
          <Button
            className="scroll-top-button"
            isIconOnly
            onPress={() => window.scrollTo({ top: 0, behavior: 'smooth' })}
            aria-label="Scroll to top"
          >
            <ArrowUp size={20} strokeWidth={2.4} aria-hidden="true" />
          </Button>
        )}
      </div>
    </DisplaySettingsContext.Provider>
  );
}

function NextEventBanner({ sessions, now, onClick }) {
  const { timeFormat, fullDateFormat } = useDisplaySettings();
  const isWeekSchedule = sessions.some((session) => session.series);
  const liveSessions = getLiveSessions(sessions, now);
  const displaySessions = liveSessions.length ? liveSessions : [getNextSession(sessions, now)].filter(Boolean);

  if (!displaySessions.length) {
    return (
      <Card className="next-event-card is-empty is-static">
        <span className="next-event-kicker">
          <i /> Next up
        </span>
        <strong>No upcoming sessions in this season</strong>
      </Card>
    );
  }

  const concurrentWeekSessions = isWeekSchedule ? liveSessions : [];
  if (concurrentWeekSessions.length > 1) {
    return (
      <Card className="next-event-card is-live-card is-static">
        <div className="concurrent-live-wrap">
          <span className="next-event-kicker">
            <i /> Live now
          </span>
          <div className="concurrent-live-content">
            <div className="concurrent-live-list">
              {concurrentWeekSessions.map((session) => {
                const end = new Date(session.date.getTime() + session.duration * 60000);
                return (
                  <button
                    type="button"
                    className="concurrent-live-entry"
                    onClick={() => onClick(session.round)}
                    key={`${session.series}-${session.iso}-${session.name}`}
                    aria-label={`Open ${session.round.name} ${session.name.replaceAll('_', ' ')} details`}
                  >
                    <strong>{session.round.name}</strong>
                    <small>
                      {session.series} · {session.name.replaceAll('_', ' ')} · ends {timeFormat.format(end)}
                      {formatDuration(session.duration) ? ` · ${formatDuration(session.duration)}` : ''}
                    </small>
                  </button>
                );
              })}
            </div>
            <Chip size="sm" className="live-chip concurrent-live-count">
              {concurrentWeekSessions.length} LIVE
            </Chip>
          </div>
        </div>
      </Card>
    );
  }

  const hasLive = liveSessions.length > 0;
  return (
    <Card className={`next-event-card ${hasLive ? 'is-live-card' : ''}`}>
      {displaySessions.map((session) => {
        const live = isSessionLive(session, now);
        const end = live ? new Date(session.date.getTime() + session.duration * 60000) : null;
        const remaining = Math.max(0, (live ? end : session.date) - now);
        const totalSeconds = Math.floor(remaining / 1000);
        const days = Math.floor(totalSeconds / 86400);
        const hours = Math.floor((totalSeconds % 86400) / 3600);
        const minutes = Math.floor((totalSeconds % 3600) / 60);
        const seconds = totalSeconds % 60;

        return (
          <button
            type="button"
            className={`next-event-item ${live ? 'is-live' : ''}`}
            onClick={() => onClick(session.round)}
            key={`${session.series ?? ''}-${session.iso}-${session.name}`}
          >
            <span className="next-event-kicker">
              <i /> {live ? 'Live now' : 'Next session'}
            </span>
            <span className="next-event-copy">
              <strong>{session.round.name}</strong>
              <small>
                {session.round?.category ? `${session.round.category} · ` : ''}
                {session.name.replaceAll('_', ' ')} ·{' '}
                {live ? `ends ${timeFormat.format(end)}` : `${fullDateFormat.format(session.date)} at ${timeFormat.format(session.date)}`}
                {formatDuration(session.duration) ? ` · ${formatDuration(session.duration)}` : ''}
              </small>
            </span>
            {live ? (
              <Chip size="sm" className="live-chip">LIVE</Chip>
            ) : (
              <span
                className="countdown"
                aria-label={`Starts in ${days} days, ${hours} hours, ${minutes} minutes, ${seconds} seconds`}
              >
                <b>{String(days).padStart(2, '0')}</b>
                <em>d</em>
                <b>{String(hours).padStart(2, '0')}</b>
                <em>h</em>
                <b>{String(minutes).padStart(2, '0')}</b>
                <em>m</em>
                <b>{String(seconds).padStart(2, '0')}</b>
                <em>s</em>
              </span>
            )}
            <span className="next-event-arrow">
              <ArrowUpRight size={17} strokeWidth={2.2} aria-hidden="true" />
            </span>
          </button>
        );
      })}
    </Card>
  );
}

function RaceCard({ round, onClick }) {
  const { timeFormat, fullDateFormat, rangeDateFormat } = useDisplaySettings();
  const isCancelled = round.status?.toLowerCase() === 'cancelled';
  const mainRace = round.sessions.find((session) => session.name.toLowerCase() === 'race') ?? round.sessions.at(-1);
  const cardId = `race-round-${round.category ? `${round.category.toLowerCase().replace(/\s+/g, '-')}-` : ''}${round.round}`;

  return (
    <button
      id={cardId}
      type="button"
      className={`race-card-button ${isCancelled ? 'cancelled' : ''}`}
      onClick={isCancelled ? undefined : onClick}
      disabled={isCancelled}
      aria-disabled={isCancelled}
    >
      <Card className="race-card">
        <div className="card-topline">
          <div className="card-topline-meta">
            {round.category && <Chip size="sm" className="card-category-chip">{round.category}</Chip>}
            <span>Round {String(round.round).padStart(2, '0')}</span>
            {isCancelled && <Chip size="sm" className="card-status-chip cancelled">Cancelled</Chip>}
          </div>
          {!isCancelled && (
            <span className="card-arrow">
              <ArrowUpRight size={14} strokeWidth={2.25} aria-hidden="true" />
            </span>
          )}
        </div>

        <Card.Title className="race-card-title">{round.name}</Card.Title>

        <div className="card-date-range">
          <span>{formatOrNull(rangeDateFormat, round.start)}</span>
          <span className="range-line" />
          <span>{formatOrNull(rangeDateFormat, round.finish)}</span>
        </div>

        <Card.Footer className="race-card-footer">
          <div className="main-race">
            <span className="race-flag">◆</span>
            <span>
              <small>
                {isCancelled ? 'Status · Cancelled' : (
                  <>Main race{formatDuration(mainRace?.duration) ? ` · ${formatDuration(mainRace.duration)}` : ''}</>
                )}
              </small>
              <strong>
                {formatOrNull(fullDateFormat, mainRace?.date)} · {formatOrNull(timeFormat, mainRace?.date)}
              </strong>
            </span>
          </div>
        </Card.Footer>
      </Card>
    </button>
  );
}

function RaceWeekendSection({ title, rounds, onSelect, elapsed = false, emptyMessage = 'No races scheduled yet' }) {
  return (
    <section className={`race-section ${elapsed ? 'elapsed-race-section' : ''}`}>
      <div className="section-heading large">
        <div>
          <p className="eyebrow accent">{elapsed ? 'History' : 'The season'}</p>
          <h2>{title}</h2>
        </div>
        <span className="race-count">{rounds.length} rounds</span>
      </div>

      {rounds.length ? (
        <div className="race-grid">
          {rounds.map((round) => (
            <RaceCard
              key={round.category ? `${round.category}-${round.round}` : round.round}
              round={round}
              onClick={() => onSelect(round)}
            />
          ))}
        </div>
      ) : (
        <EmptyState className="glass-empty-state">
          <span>◎</span>
          <h3>{emptyMessage}</h3>
          <p>{elapsed ? 'Completed race weekends will appear here.' : 'Add rounds to data/<year>.json to see them here.'}</p>
        </EmptyState>
      )}
    </section>
  );
}

function getChampionshipGroups(championships) {
  const groups = new Map();
  Object.entries(championships).forEach(([name, config]) => {
    if (!config.feeder) groups.set(name, { name, children: [] });
  });
  Object.entries(championships).forEach(([name, config]) => {
    if (config.feeder && config.parent) {
      if (!groups.has(config.parent)) groups.set(config.parent, { name: config.parent, children: [] });
      groups.get(config.parent).children.push(name);
    }
  });
  return [...groups.values()];
}

function ChampionshipList({ groups, page, series, expandedSeries, setExpandedSeries, onSelect }) {
  return (
    <div className="series-list">
      {groups.map((group) => {
        const isActive = page === 'calendar' && series === group.name;
        const isExpanded = expandedSeries === group.name;
        const hasChildren = group.children.length > 0;

        return (
          <div className="series-group" key={group.name}>
            <div className="feeder-toggle-row">
              <Button
                className={`nav-item-btn ${isActive ? 'is-active' : ''}`}
                onPress={() => {
                  onSelect(group.name);
                  if (hasChildren) setExpandedSeries((current) => (current === group.name ? '' : group.name));
                }}
              >
                <span className="series-logo">{group.name.slice(0, 2).toUpperCase()}</span>
                <span className="nav-item-label">{group.name}</span>
              </Button>
              {hasChildren && (
                <Button
                  size="sm"
                  isIconOnly
                  variant="ghost"
                  className="feeder-chevron-btn"
                  aria-label={`Toggle ${group.name} feeder series`}
                  aria-expanded={isExpanded}
                  onPress={() => setExpandedSeries((current) => (current === group.name ? '' : group.name))}
                >
                  <ChevronDown
                    size={15}
                    strokeWidth={2.25}
                    className={`feeder-chevron-icon ${isExpanded ? 'expanded' : ''}`}
                    aria-hidden="true"
                  />
                </Button>
              )}
            </div>

            {hasChildren && isExpanded && (
              <div className="feeder-list">
                {group.children.map((child) => (
                  <Button
                    key={child}
                    className={`nav-item-btn feeder-item ${page === 'calendar' && series === child ? 'is-active' : ''}`}
                    onPress={() => onSelect(child)}
                  >
                    <span className="series-logo">{child.slice(0, 2).toUpperCase()}</span>
                    <span className="nav-item-label">{child}</span>
                  </Button>
                ))}
              </div>
            )}
          </div>
        );
      })}
    </div>
  );
}

function RaceDetailsModal({ round, now, onClose }) {
  const { timezoneLabel, timeFormat, fullDateFormat, rangeDateFormat } = useDisplaySettings();
  const detailsRef = useRef(null);
  const isCancelled = round?.status?.toLowerCase() === 'cancelled';

  return (
    <Modal.Backdrop
      isOpen={Boolean(round)}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
      variant="blur"
    >
      <Modal.Container placement="center" scroll="inside">
        {round && (
          <Modal.Dialog
            ref={detailsRef}
            data-screenshot-target
            className="details-modal-dialog"
            aria-label={`${round.name} details`}
          >
            <Modal.Header className="details-header">
              <div>
                <p className="eyebrow accent">
                  {round.category ? (
                    <>
                      <span className="category-pill-accent">{round.category}</span> ·{' '}
                    </>
                  ) : null}
                  Round {String(round.round).padStart(2, '0')} · {formatOrNull(rangeDateFormat, round.start)}
                  {isCancelled ? (
                    <Chip size="sm" className="card-status-chip cancelled" style={{ marginLeft: 8 }}>
                      Cancelled
                    </Chip>
                  ) : null}
                </p>
                <Modal.Heading className="details-heading">{round.name}</Modal.Heading>
              </div>
              <div className="details-actions">
                <ScreenshotButton
                  targetRef={detailsRef}
                  filename={`${round.name.replaceAll(' ', '-').toLowerCase()}-details`}
                />
                <Modal.CloseTrigger aria-label="Close details" />
              </div>
            </Modal.Header>

            <Modal.Body className="details-body">
              <p className="details-timezone">
                All times in <strong>{timezoneLabel}</strong>
              </p>
              <div className="session-list">
                {round.sessions.map((session) => {
                  const calendarUrl = isSessionElapsed(session, now) ? null : googleCalendarUrl(session, round.name);
                  return (
                    <div
                      className={`session-row ${session.name.toLowerCase() === 'race' ? 'featured' : ''}`}
                      key={`${session.name}-${session.iso}`}
                    >
                      <span className="session-dot" />
                      <span className="session-name">
                        <span>{session.name.replaceAll('_', ' ')}</span>
                        {calendarUrl && (
                          <a
                            className="calendar-icon-link"
                            href={calendarUrl}
                            target="_blank"
                            rel="noreferrer"
                            data-html2canvas-ignore="true"
                            aria-label={`Add ${session.name.replaceAll('_', ' ')} to Google Calendar`}
                            title="Add to Google Calendar"
                          >
                            <CalendarPlus size={13} strokeWidth={2.2} aria-hidden="true" />
                          </a>
                        )}
                      </span>
                      <span className="session-date">{formatOrNull(fullDateFormat, session.date)}</span>
                      <strong className="session-time">
                        {formatOrNull(timeFormat, session.date)}
                        {formatDuration(session.duration) ? (
                          <small className="session-duration">{formatDuration(session.duration)}</small>
                        ) : null}
                      </strong>
                    </div>
                  );
                })}
              </div>
            </Modal.Body>
          </Modal.Dialog>
        )}
      </Modal.Container>
    </Modal.Backdrop>
  );
}
