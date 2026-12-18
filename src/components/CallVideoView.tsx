import React from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import NativeCallVideoView from '../../specs/CallVideoViewNativeComponent';

/**
 * Renders the local camera preview or the remote video. The native view finds its track by
 * stream type, so it can mount before or after the track exists.
 */
export function CallVideoView({
  stream,
  mirror = false,
  scaleMode = 'cover',
  overlay = false,
  style,
}: {
  stream: 'local' | 'remote';
  mirror?: boolean;
  scaleMode?: 'cover' | 'contain';
  /** Draw above other video (floating preview). Fixed for the view's lifetime. */
  overlay?: boolean;
  style?: StyleProp<ViewStyle>;
}) {
  return (
    <NativeCallVideoView
      streamType={stream}
      mirror={mirror}
      scaleMode={scaleMode}
      overlay={overlay}
      style={style}
      accessibilityLabel={
        stream === 'local' ? 'Your camera preview' : 'Remote video'
      }
    />
  );
}
