export const colors = {
  bg: '#090D15',
  surface: '#111827',
  surfaceRaised: '#172033',
  border: '#232F45',
  text: '#F3F6FB',
  textMuted: '#93A0B8',
  textFaint: '#5F6C84',
  accent: '#4C8DFF',
  accentSoft: 'rgba(76, 141, 255, 0.14)',
  success: '#2FD08A',
  successSoft: 'rgba(47, 208, 138, 0.14)',
  warning: '#F5B84B',
  warningSoft: 'rgba(245, 184, 75, 0.14)',
  danger: '#FF5A5F',
  dangerSoft: 'rgba(255, 90, 95, 0.14)',
  scrim: 'rgba(6, 9, 15, 0.62)',
  white: '#FFFFFF',
  black: '#000000',
};

export const radius = { sm: 10, md: 14, lg: 20, xl: 28, pill: 999 };

export const space = { xs: 4, sm: 8, md: 12, lg: 16, xl: 24, xxl: 32 };

export const type = {
  display: { fontSize: 30, fontWeight: '800' as const, letterSpacing: -0.5 },
  title: { fontSize: 20, fontWeight: '700' as const },
  body: { fontSize: 15, lineHeight: 21 },
  small: { fontSize: 13, lineHeight: 18 },
  label: {
    fontSize: 12,
    fontWeight: '700' as const,
    letterSpacing: 0.8,
    textTransform: 'uppercase' as const,
  },
  mono: { fontFamily: 'monospace' },
};

export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

export const toneColors: Record<Tone, { fg: string; bg: string }> = {
  neutral: { fg: colors.textMuted, bg: colors.surfaceRaised },
  info: { fg: colors.accent, bg: colors.accentSoft },
  success: { fg: colors.success, bg: colors.successSoft },
  warning: { fg: colors.warning, bg: colors.warningSoft },
  danger: { fg: colors.danger, bg: colors.dangerSoft },
};
