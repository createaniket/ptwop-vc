/**
 * Small line icons drawn with plain Views, so the app needs no icon font or SVG dependency.
 * An `off` variant adds the usual diagonal slash.
 */
import React from 'react';
import { StyleSheet, View } from 'react-native';

export type IconName =
  | 'mic'
  | 'camera'
  | 'flip'
  | 'speaker'
  | 'earpiece'
  | 'end';

export function Icon({
  name,
  color,
  off = false,
}: {
  name: IconName;
  color: string;
  off?: boolean;
}) {
  return (
    <View
      style={styles.box}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
    >
      {render(name, color)}
      {off ? <View style={[styles.slash, { backgroundColor: color }]} /> : null}
    </View>
  );
}

function render(name: IconName, color: string) {
  switch (name) {
    case 'mic':
      return (
        <>
          <View
            style={[
              styles.micHead,
              { borderColor: color, backgroundColor: color },
            ]}
          />
          <View style={[styles.micCup, { borderColor: color }]} />
          <View style={[styles.micStem, { backgroundColor: color }]} />
        </>
      );
    case 'camera':
      return (
        <View style={styles.row}>
          <View style={[styles.camBody, { backgroundColor: color }]} />
          <View style={[styles.camLens, { borderRightColor: color }]} />
        </View>
      );
    case 'flip':
      return (
        <>
          <View style={[styles.flipRing, { borderColor: color }]} />
          <View style={[styles.flipArrow, { borderBottomColor: color }]} />
        </>
      );
    case 'speaker':
    case 'earpiece':
      return (
        <View style={styles.row}>
          <View style={[styles.spkBox, { backgroundColor: color }]} />
          <View style={[styles.spkCone, { borderRightColor: color }]} />
          <View style={[styles.spkWave, { borderColor: color }]} />
          {name === 'speaker' ? (
            <View style={[styles.spkWaveOuter, { borderColor: color }]} />
          ) : null}
        </View>
      );
    case 'end':
      return <View style={[styles.handset, { backgroundColor: color }]} />;
  }
}

const styles = StyleSheet.create({
  box: {
    width: 28,
    height: 28,
    alignItems: 'center',
    justifyContent: 'center',
  },
  row: { flexDirection: 'row', alignItems: 'center' },
  slash: {
    position: 'absolute',
    width: 30,
    height: 2.5,
    borderRadius: 2,
    transform: [{ rotate: '-45deg' }],
  },
  micHead: {
    width: 9,
    height: 14,
    borderRadius: 5,
    borderWidth: 2,
    marginTop: -2,
  },
  micCup: {
    width: 15,
    height: 9,
    borderWidth: 2,
    borderTopWidth: 0,
    borderBottomLeftRadius: 8,
    borderBottomRightRadius: 8,
    marginTop: -6,
  },
  micStem: { width: 2, height: 4 },
  camBody: { width: 17, height: 13, borderRadius: 3 },
  camLens: {
    width: 0,
    height: 0,
    borderTopWidth: 5,
    borderBottomWidth: 5,
    borderRightWidth: 7,
    borderTopColor: 'transparent',
    borderBottomColor: 'transparent',
    marginLeft: 1,
  },
  flipRing: {
    width: 20,
    height: 20,
    borderRadius: 10,
    borderWidth: 2.5,
    borderTopColor: 'transparent',
    transform: [{ rotate: '45deg' }],
  },
  flipArrow: {
    position: 'absolute',
    top: 3,
    right: 3,
    width: 0,
    height: 0,
    borderLeftWidth: 5,
    borderRightWidth: 5,
    borderBottomWidth: 7,
    borderLeftColor: 'transparent',
    borderRightColor: 'transparent',
    transform: [{ rotate: '135deg' }],
  },
  spkBox: { width: 5, height: 8, borderRadius: 1 },
  spkCone: {
    width: 0,
    height: 0,
    borderTopWidth: 7,
    borderBottomWidth: 7,
    borderRightWidth: 7,
    borderTopColor: 'transparent',
    borderBottomColor: 'transparent',
    transform: [{ rotate: '180deg' }],
  },
  spkWave: {
    width: 8,
    height: 10,
    marginLeft: 2,
    borderWidth: 2,
    borderLeftWidth: 0,
    borderTopRightRadius: 6,
    borderBottomRightRadius: 6,
  },
  spkWaveOuter: {
    width: 8,
    height: 16,
    marginLeft: -3,
    borderWidth: 2,
    borderLeftWidth: 0,
    borderTopRightRadius: 9,
    borderBottomRightRadius: 9,
  },
  handset: {
    width: 26,
    height: 9,
    borderRadius: 5,
    transform: [{ rotate: '-12deg' }],
  },
});
