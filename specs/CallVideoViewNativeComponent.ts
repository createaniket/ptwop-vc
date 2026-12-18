/**
 * Fabric component that renders a WebRTC video track with a native SurfaceViewRenderer.
 * The view attaches itself to the current local or remote track in the native VideoTrackRegistry,
 * so it works no matter whether the track or the view appears first.
 */
import type { CodegenTypes, HostComponent, ViewProps } from 'react-native';
import { codegenNativeComponent } from 'react-native';

export interface NativeProps extends ViewProps {
  /** 'local' renders the camera preview, 'remote' renders the peer's video. */
  streamType?: CodegenTypes.WithDefault<'local' | 'remote', 'remote'>;
  mirror?: CodegenTypes.WithDefault<boolean, false>;
  /** cover = fill and crop, contain = letterbox. */
  scaleMode?: CodegenTypes.WithDefault<'cover' | 'contain', 'cover'>;
  /** Draw above other video surfaces (use for the floating local preview). */
  overlay?: CodegenTypes.WithDefault<boolean, false>;
}

export default codegenNativeComponent<NativeProps>(
  'CallVideoView',
) as HostComponent<NativeProps>;
