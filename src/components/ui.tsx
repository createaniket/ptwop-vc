import React, { useEffect, useRef } from 'react';
import {
  ActivityIndicator,
  Animated,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
  type StyleProp,
  type TextInputProps,
  type ViewStyle,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors, radius, space, toneColors, type, type Tone } from '../theme';

export function Screen({
  children,
  scroll = true,
  footer,
}: {
  children: React.ReactNode;
  scroll?: boolean;
  footer?: React.ReactNode;
}) {
  const insets = useSafeAreaInsets();
  const padding = {
    paddingTop: insets.top + space.md,
    paddingBottom: footer ? space.lg : insets.bottom + space.xl,
  };
  return (
    <View style={styles.screen}>
      {scroll ? (
        <ScrollView
          contentContainerStyle={[styles.screenContent, padding]}
          keyboardShouldPersistTaps="handled"
        >
          {children}
        </ScrollView>
      ) : (
        <View style={[styles.screenContent, styles.flex, padding]}>
          {children}
        </View>
      )}
      {footer ? (
        <View
          style={[styles.footer, { paddingBottom: insets.bottom + space.lg }]}
        >
          {footer}
        </View>
      ) : null}
    </View>
  );
}

export function Header({
  title,
  subtitle,
  onBack,
  backLabel = 'Back',
}: {
  title: string;
  subtitle?: string;
  onBack?: () => void;
  backLabel?: string;
}) {
  return (
    <View style={styles.header}>
      {onBack ? (
        <Pressable
          onPress={onBack}
          hitSlop={12}
          accessibilityRole="button"
          accessibilityLabel={backLabel}
          style={({ pressed }) => [
            styles.backButton,
            pressed && styles.pressed,
          ]}
        >
          <Text style={styles.backText}>‹ {backLabel}</Text>
        </Pressable>
      ) : null}
      <Text style={styles.title} accessibilityRole="header">
        {title}
      </Text>
      {subtitle ? <Text style={styles.subtitle}>{subtitle}</Text> : null}
    </View>
  );
}

export function Card({
  children,
  style,
}: {
  children: React.ReactNode;
  style?: StyleProp<ViewStyle>;
}) {
  return <View style={[styles.card, style]}>{children}</View>;
}

export function SectionLabel({ children }: { children: React.ReactNode }) {
  return <Text style={styles.sectionLabel}>{children}</Text>;
}

type ButtonVariant = 'primary' | 'secondary' | 'danger' | 'success' | 'ghost';

export function Button({
  label,
  onPress,
  variant = 'primary',
  loading = false,
  disabled = false,
  style,
  accessibilityHint,
}: {
  label: string;
  onPress: () => void;
  variant?: ButtonVariant;
  loading?: boolean;
  disabled?: boolean;
  style?: StyleProp<ViewStyle>;
  accessibilityHint?: string;
}) {
  const v = buttonVariants[variant];
  const inactive = disabled || loading;
  return (
    <Pressable
      onPress={onPress}
      disabled={inactive}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityHint={accessibilityHint}
      accessibilityState={{ disabled: inactive, busy: loading }}
      style={({ pressed }) => [
        styles.button,
        { backgroundColor: v.bg, borderColor: v.border },
        pressed && !inactive && styles.pressed,
        disabled && styles.disabled,
        style,
      ]}
    >
      {loading ? (
        <ActivityIndicator color={v.fg} />
      ) : (
        <Text style={[styles.buttonText, { color: v.fg }]}>{label}</Text>
      )}
    </Pressable>
  );
}

const buttonVariants: Record<
  ButtonVariant,
  { bg: string; fg: string; border: string }
> = {
  primary: { bg: colors.accent, fg: colors.white, border: colors.accent },
  success: { bg: colors.success, fg: '#04140C', border: colors.success },
  danger: { bg: colors.danger, fg: colors.white, border: colors.danger },
  secondary: {
    bg: colors.surfaceRaised,
    fg: colors.text,
    border: colors.border,
  },
  ghost: { bg: 'transparent', fg: colors.textMuted, border: colors.border },
};

export function StatusPill({
  label,
  tone = 'neutral',
  pulse = false,
}: {
  label: string;
  tone?: Tone;
  pulse?: boolean;
}) {
  const c = toneColors[tone];
  return (
    <View
      style={[styles.pill, { backgroundColor: c.bg }]}
      accessibilityRole="text"
      accessibilityLabel={`Status: ${label}`}
    >
      <PulseDot color={c.fg} active={pulse} />
      <Text style={[styles.pillText, { color: c.fg }]}>{label}</Text>
    </View>
  );
}

export function PulseDot({
  color,
  active,
  size = 8,
}: {
  color: string;
  active: boolean;
  size?: number;
}) {
  const opacity = useRef(new Animated.Value(1)).current;
  useEffect(() => {
    if (!active) {
      opacity.setValue(1);
      return;
    }
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(opacity, {
          toValue: 0.25,
          duration: 700,
          useNativeDriver: true,
        }),
        Animated.timing(opacity, {
          toValue: 1,
          duration: 700,
          useNativeDriver: true,
        }),
      ]),
    );
    loop.start();
    return () => loop.stop();
  }, [active, opacity]);
  return (
    <Animated.View
      style={{
        width: size,
        height: size,
        borderRadius: size / 2,
        backgroundColor: color,
        opacity,
      }}
    />
  );
}

export function Field({
  label,
  error,
  hint,
  ...input
}: TextInputProps & { label: string; error?: string | null; hint?: string }) {
  return (
    <View style={styles.field}>
      <Text style={styles.fieldLabel}>{label}</Text>
      <TextInput
        placeholderTextColor={colors.textFaint}
        selectionColor={colors.accent}
        {...input}
        style={[styles.input, error ? styles.inputError : null, input.style]}
        accessibilityLabel={label}
      />
      {error ? (
        <Text style={styles.fieldError}>{error}</Text>
      ) : hint ? (
        <Text style={styles.fieldHint}>{hint}</Text>
      ) : null}
    </View>
  );
}

export function CopyRow({
  label,
  value,
  large = false,
  onCopy,
}: {
  label: string;
  value: string;
  large?: boolean;
  onCopy: () => void;
}) {
  return (
    <View style={styles.copyRow}>
      <View style={styles.flex}>
        <Text style={styles.copyLabel}>{label}</Text>
        <Text
          style={[large ? styles.copyValueLarge : styles.copyValue]}
          selectable
        >
          {value}
        </Text>
      </View>
      <Pressable
        onPress={onCopy}
        accessibilityRole="button"
        accessibilityLabel={`Copy ${label}`}
        style={({ pressed }) => [styles.copyButton, pressed && styles.pressed]}
      >
        <Text style={styles.copyButtonText}>Copy</Text>
      </Pressable>
    </View>
  );
}

export function Divider() {
  return <View style={styles.divider} />;
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  screen: { flex: 1, backgroundColor: colors.bg },
  screenContent: { paddingHorizontal: space.lg, gap: space.lg },
  footer: {
    paddingHorizontal: space.lg,
    paddingTop: space.md,
    gap: space.sm,
    borderTopWidth: StyleSheet.hairlineWidth,
    borderTopColor: colors.border,
    backgroundColor: colors.bg,
  },
  header: { gap: space.xs, marginBottom: space.xs },
  backButton: {
    alignSelf: 'flex-start',
    paddingVertical: space.xs,
    marginBottom: space.xs,
  },
  backText: { color: colors.accent, fontSize: 15, fontWeight: '600' },
  title: { ...type.display, color: colors.text },
  subtitle: { ...type.body, color: colors.textMuted },
  card: {
    backgroundColor: colors.surface,
    borderRadius: radius.lg,
    borderWidth: StyleSheet.hairlineWidth,
    borderColor: colors.border,
    padding: space.lg,
    gap: space.md,
  },
  sectionLabel: { ...type.label, color: colors.textFaint },
  button: {
    minHeight: 52,
    borderRadius: radius.md,
    borderWidth: 1,
    paddingHorizontal: space.lg,
    alignItems: 'center',
    justifyContent: 'center',
  },
  buttonText: { fontSize: 16, fontWeight: '700' },
  pressed: { opacity: 0.75 },
  disabled: { opacity: 0.4 },
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-start',
    gap: space.sm,
    paddingHorizontal: space.md,
    paddingVertical: 6,
    borderRadius: radius.pill,
  },
  pillText: { fontSize: 13, fontWeight: '700' },
  field: { gap: 6 },
  fieldLabel: { ...type.small, color: colors.textMuted, fontWeight: '600' },
  input: {
    height: 52,
    borderRadius: radius.md,
    borderWidth: 1,
    borderColor: colors.border,
    backgroundColor: colors.bg,
    color: colors.text,
    paddingHorizontal: space.md,
    fontSize: 17,
  },
  inputError: { borderColor: colors.danger },
  fieldError: { ...type.small, color: colors.danger },
  fieldHint: { ...type.small, color: colors.textFaint },
  copyRow: { flexDirection: 'row', alignItems: 'center', gap: space.md },
  copyLabel: { ...type.small, color: colors.textMuted },
  copyValue: {
    fontSize: 20,
    fontWeight: '700',
    color: colors.text,
    ...type.mono,
  },
  copyValueLarge: {
    fontSize: 34,
    fontWeight: '800',
    color: colors.text,
    letterSpacing: 6,
    ...type.mono,
  },
  copyButton: {
    paddingHorizontal: space.md,
    paddingVertical: space.sm,
    borderRadius: radius.sm,
    backgroundColor: colors.accentSoft,
  },
  copyButtonText: { color: colors.accent, fontWeight: '700', fontSize: 14 },
  divider: { height: StyleSheet.hairlineWidth, backgroundColor: colors.border },
});
