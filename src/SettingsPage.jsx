import React from 'react';
import {
  Autocomplete,
  Card,
  ListBox,
  SearchField,
  Select,
  useFilter,
} from '@heroui/react';
import { Check, ChevronDown, Search } from 'lucide-react';
import './styles/settings.css';

function getTimezoneOffset(timeZone) {
  try {
    const offset = new Intl.DateTimeFormat('en', { timeZone, timeZoneName: 'longOffset' })
      .formatToParts(new Date())
      .find((part) => part.type === 'timeZoneName')?.value ?? 'GMT';
    return offset === 'GMT' ? 'UTC+00:00' : offset.replace(/^GMT/, 'UTC');
  } catch {
    return 'UTC+00:00';
  }
}

function getTimezoneOptions() {
  const fallback = [
    'UTC', 'America/Los_Angeles', 'America/Denver', 'America/Chicago', 'America/New_York',
    'America/Sao_Paulo', 'Europe/London', 'Europe/Paris', 'Europe/Athens', 'Africa/Cairo',
    'Asia/Dubai', 'Asia/Kolkata', 'Asia/Singapore', 'Asia/Tokyo', 'Australia/Sydney', 'Pacific/Auckland',
  ];
  const zones = typeof Intl.supportedValuesOf === 'function' ? Intl.supportedValuesOf('timeZone') : fallback;
  return Array.from(new Set(['UTC', ...zones]))
    .map((value) => {
      const offset = getTimezoneOffset(value);
      const match = offset.match(/^UTC([+-])(\d{2}):(\d{2})$/);
      const offsetMinutes = match ? (Number(match[2]) * 60 + Number(match[3])) * (match[1] === '+' ? 1 : -1) : 0;
      return { value, label: value.replaceAll('_', ' '), offset, offsetMinutes };
    })
    .sort((a, b) => a.offsetMinutes - b.offsetMinutes || a.label.localeCompare(b.label));
}

const timezoneOptions = getTimezoneOptions();

export default function SettingsPage({ settings, setSettings, championships, onLandingPage, timezoneLabel }) {
  const landingValue = settings.landingPage === 'week'
    ? 'week'
    : championships.includes(settings.landingPage)
      ? settings.landingPage
      : championships[0] ?? 'week';

  return (
    <section className="settings-page">
      <header className="page-heading settings-page-heading">
        <div>
          <p className="eyebrow accent">
            Preferences <span className="heading-rule" />
          </p>
          <h1>Settings</h1>
          <p className="subheading">Customize startup view, date &amp; clock formatting, and displayed timezone.</p>
        </div>
      </header>

      <div className="settings-groups">
        <Card className="settings-group-card">
          <div className="settings-group-meta">
            <p className="eyebrow accent">Startup</p>
            <h2>Landing page</h2>
          </div>
          <div className="settings-field">
            <span className="settings-field-label">Open on</span>
            <StyledDropdown
              id="landing-page"
              label="Landing page"
              value={landingValue}
              options={[
                { value: 'week', label: 'This week', description: 'Weekly overview' },
                ...championships.map((name) => ({ value: name, label: name, description: 'Season calendar' })),
              ]}
              onChange={onLandingPage}
            />
          </div>
        </Card>

        <Card className="settings-group-card">
          <div className="settings-group-meta">
            <p className="eyebrow accent">Display</p>
            <h2>Date &amp; time</h2>
          </div>
          <div className="settings-field">
            <span className="settings-field-label">Format</span>
            <StyledDropdown
              id="date-time-format"
              label="Date and time format"
              value={settings.dateTimeFormat}
              options={[
                { value: 'auto', label: 'Automatic', description: 'Use browser preferences' },
                { value: 'manual', label: 'Manual override', description: 'Choose date and clock formats' },
              ]}
              onChange={(value) => setSettings((current) => ({ ...current, dateTimeFormat: value }))}
            />
          </div>

          {settings.dateTimeFormat === 'manual' && (
            <>
              <div className="settings-field">
                <span className="settings-field-label">Date order</span>
                <StyledDropdown
                  id="date-order"
                  label="Date order"
                  value={settings.dateStyle}
                  options={[
                    { value: 'dmy', label: 'DD / MM / YYYY', description: 'Day, month, year' },
                    { value: 'mdy', label: 'MM / DD / YYYY', description: 'Month, day, year' },
                    { value: 'ymd', label: 'YYYY / MM / DD', description: 'Year, month, day' },
                  ]}
                  onChange={(value) => setSettings((current) => ({ ...current, dateStyle: value }))}
                />
              </div>

              <div className="settings-field">
                <span className="settings-field-label">Clock</span>
                <StyledDropdown
                  id="clock-format"
                  label="Clock format"
                  value={settings.timeStyle}
                  options={[
                    { value: '12', label: '12-hour', description: 'AM / PM clock' },
                    { value: '24', label: '24-hour', description: '00:00 clock' },
                  ]}
                  onChange={(value) => setSettings((current) => ({ ...current, timeStyle: value }))}
                />
              </div>
            </>
          )}
        </Card>

        <Card className="settings-group-card">
          <div className="settings-group-meta">
            <p className="eyebrow accent">Time</p>
            <h2>Timezone</h2>
          </div>
          <div className="settings-field">
            <span className="settings-field-label">Timezone</span>
            <StyledDropdown
              id="timezone-mode"
              label="Timezone mode"
              value={settings.timezoneMode}
              options={[
                { value: 'auto', label: 'Automatic', description: timezoneLabel },
                { value: 'manual', label: 'Manual override', description: 'Choose an IANA timezone' },
              ]}
              onChange={(value) => setSettings((current) => ({ ...current, timezoneMode: value }))}
            />
          </div>

          {settings.timezoneMode === 'manual' && (
            <div className="settings-field">
              <span className="settings-field-label">IANA timezone</span>
              <TimezoneSelect
                value={settings.manualTimezone}
                onChange={(value) => setSettings((current) => ({ ...current, manualTimezone: value }))}
              />
            </div>
          )}
        </Card>
      </div>
    </section>
  );
}

export function StyledDropdown({ id, label, value, options, onChange }) {
  const selected = options.find((option) => option.value === value) ?? options[0];

  return (
    <Select
      id={id}
      aria-label={label}
      className="heroui-select-root"
      selectedKey={value}
      onSelectionChange={(key) => {
        if (key !== null && key !== undefined) onChange(String(key));
      }}
    >
      <Select.Trigger className="heroui-select-trigger">
        <span className="heroui-select-copy">
          <strong>{selected?.label ?? value}</strong>
          {selected?.description && <span className="heroui-select-sub">{selected.description}</span>}
        </span>
        <span className="heroui-select-chevron" aria-hidden="true">
          <ChevronDown size={15} strokeWidth={2.3} />
        </span>
      </Select.Trigger>

      <Select.Popover className="heroui-select-popover">
        <ListBox className="heroui-listbox" aria-label={`Choose ${label.toLowerCase()}`}>
          {options.map((option, index) => (
            <ListBox.Item
              key={option.value}
              id={option.value}
              textValue={option.label}
              className="heroui-listbox-item"
            >
              {({ isSelected }) => (
                <>
                  <span className="option-mark" aria-hidden="true">
                    {isSelected ? <Check size={13} strokeWidth={2.6} /> : index === 0 ? 'W' : option.label.slice(0, 1)}
                  </span>
                  <span className="option-copy">
                    <strong>{option.label}</strong>
                    {option.description && <small>{option.description}</small>}
                  </span>
                  {isSelected && <span className="option-check-chip">Active</span>}
                </>
              )}
            </ListBox.Item>
          ))}
        </ListBox>
      </Select.Popover>
    </Select>
  );
}

function TimezoneSelect({ value, onChange }) {
  const { contains } = useFilter({ sensitivity: 'base' });
  const selected = timezoneOptions.find((option) => option.value === value);

  return (
    <Autocomplete
      aria-label={`Timezone: ${selected?.label ?? value}`}
      className="heroui-select-root"
      selectedKey={value}
      onSelectionChange={(key) => {
        if (key !== null && key !== undefined) onChange(String(key));
      }}
    >
      <Autocomplete.Trigger className="heroui-select-trigger">
        <span className="heroui-select-copy">
          <strong>{selected?.offset ?? 'UTC+00:00'}</strong>
          <span className="heroui-select-sub">{selected?.label ?? value}</span>
        </span>
        <span className="heroui-select-chevron" aria-hidden="true">
          <ChevronDown size={15} strokeWidth={2.3} />
        </span>
      </Autocomplete.Trigger>

      <Autocomplete.Popover className="heroui-select-popover">
        <Autocomplete.Filter filter={contains}>
          <SearchField autoFocus aria-label="Search timezones" className="timezone-search-field" fullWidth>
            <SearchField.Group className="timezone-search-group">
              <SearchField.SearchIcon>
                <Search size={14} aria-hidden="true" />
              </SearchField.SearchIcon>
              <SearchField.Input placeholder="Search city or UTC offset" />
              <SearchField.ClearButton />
            </SearchField.Group>
          </SearchField>

          <ListBox
            className="heroui-listbox"
            aria-label="Timezones"
            items={timezoneOptions}
            renderEmptyState={() => <p className="timezone-no-results">No matching timezones</p>}
          >
            {(option) => (
              <ListBox.Item
                key={option.value}
                id={option.value}
                textValue={`${option.offset} ${option.label} ${option.value}`}
                className="heroui-listbox-item"
              >
                {({ isSelected }) => (
                  <>
                    <span className="timezone-offset">{option.offset}</span>
                    <span className="option-copy">
                      <strong>{option.label}</strong>
                      <small>{option.value}</small>
                    </span>
                    {isSelected && <span className="option-check-chip">Active</span>}
                  </>
                )}
              </ListBox.Item>
            )}
          </ListBox>
        </Autocomplete.Filter>
      </Autocomplete.Popover>
    </Autocomplete>
  );
}
