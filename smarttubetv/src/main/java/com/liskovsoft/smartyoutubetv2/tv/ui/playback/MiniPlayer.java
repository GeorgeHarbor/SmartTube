package com.liskovsoft.smartyoutubetv2.tv.ui.playback;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.video.VideoListener;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.lang.ref.WeakReference;

/**
 * Fork: in-app mini player. While the player is minimized by BACK, its video keeps playing in the corner of the other screens.
 */
public final class MiniPlayer implements VideoListener {
    private static final float WIDTH_RATIO = 0.3f;
    private static final float ASPECT_RATIO_16_9 = 16f / 9;
    private static final float FULL_SCREEN_SCALE = 1 / WIDTH_RATIO;
    private static final int MARGIN_DP = 32;
    private static final long RESIZE_ANIMATION_MS = 300;
    private static final long CLOSE_ANIMATION_MS = 200;
    private static final float CLOSE_SCALE = 0.85f;
    private static WeakReference<MiniPlayer> sCurrent = new WeakReference<>(null);
    private final Activity mHost;
    private final SimpleExoPlayer mPlayer;
    private final FrameLayout mRoot;
    private final AspectRatioFrameLayout mFrame;
    private final TextureView mTexture;
    private boolean mIsClosing;

    private MiniPlayer(Activity host, SimpleExoPlayer player) {
        mHost = host;
        mPlayer = player;
        mTexture = new TextureView(host);
        mFrame = new AspectRatioFrameLayout(host);
        mFrame.addView(mTexture, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mRoot = new FrameLayout(host);
        mRoot.setTag(this);
        mRoot.setBackgroundColor(Color.BLACK);
        mRoot.addView(mFrame, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
    }

    public static boolean isEnabled(Context context) {
        return PlayerData.instance(context).getBackgroundMode() == PlayerData.BACKGROUND_MODE_MINI_PLAYER;
    }

    public static boolean isShown(Activity activity) {
        MiniPlayer miniPlayer = find(activity.getWindow().getDecorView());
        return miniPlayer != null && !miniPlayer.mIsClosing;
    }

    /**
     * Shows the minimized player in the corner of the given screen
     */
    public static void show(Activity activity) {
        SimpleExoPlayer player = getMinimizedPlayer(activity);
        ViewGroup content = activity.findViewById(android.R.id.content);

        if (player == null || content == null || find(activity.getWindow().getDecorView()) != null) {
            return;
        }

        // Shrink out of the full screen player only when it's just minimized, not when moving between screens
        MiniPlayer previous = sCurrent.get();
        boolean isJustMinimized = previous == null || previous.mRoot.getParent() == null;

        MiniPlayer miniPlayer = new MiniPlayer(activity, player);
        content.addView(miniPlayer.mRoot, miniPlayer.createLayoutParams());
        Format format = player.getVideoFormat();
        if (format != null) {
            miniPlayer.onVideoSizeChanged(format.width, format.height, format.rotationDegrees, format.pixelWidthHeightRatio);
        }
        player.addVideoListener(miniPlayer);
        player.setVideoTextureView(miniPlayer.mTexture);
        sCurrent = new WeakReference<>(miniPlayer);

        if (isJustMinimized) {
            miniPlayer.setFullScreenPivot();
            miniPlayer.mRoot.setScaleX(FULL_SCREEN_SCALE);
            miniPlayer.mRoot.setScaleY(FULL_SCREEN_SCALE);
            miniPlayer.mRoot.animate().scaleX(1).scaleY(1)
                    .setDuration(RESIZE_ANIMATION_MS).setInterpolator(new DecelerateInterpolator());
        }
    }

    public static void hide(Activity activity) {
        MiniPlayer miniPlayer = find(activity.getWindow().getDecorView());

        if (miniPlayer != null) {
            miniPlayer.release();
        }
    }

    /**
     * Fades the mini player out, then runs onClosed
     */
    public static void close(Activity activity, Runnable onClosed) {
        MiniPlayer miniPlayer = find(activity.getWindow().getDecorView());

        if (miniPlayer == null) {
            onClosed.run();
            return;
        }

        miniPlayer.mIsClosing = true;
        miniPlayer.mRoot.animate().alpha(0).scaleX(CLOSE_SCALE).scaleY(CLOSE_SCALE)
                .setDuration(CLOSE_ANIMATION_MS).setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    miniPlayer.release();
                    onClosed.run();
                });
    }

    /**
     * Grows the mini player of the screen that holds the view back to the full screen, then runs onExpanded
     */
    public static void expand(View view, Runnable onExpanded) {
        MiniPlayer miniPlayer = find(view.getRootView());

        if (miniPlayer == null || miniPlayer.mIsClosing) {
            onExpanded.run();
            return;
        }

        miniPlayer.mRoot.animate().cancel();
        miniPlayer.setFullScreenPivot();
        miniPlayer.mRoot.animate().scaleX(FULL_SCREEN_SCALE).scaleY(FULL_SCREEN_SCALE)
                .setDuration(RESIZE_ANIMATION_MS).setInterpolator(new AccelerateInterpolator())
                .withEndAction(onExpanded);
    }

    /**
     * Player engine is going away. Returns the screen that displayed the mini player.
     */
    @Nullable
    public static Activity hideCurrent() {
        MiniPlayer miniPlayer = sCurrent.get();

        if (miniPlayer == null || miniPlayer.mRoot.getParent() == null) {
            return null;
        }

        miniPlayer.release();
        return miniPlayer.mHost;
    }

    @Override
    public void onVideoSizeChanged(int width, int height, int unappliedRotationDegrees, float pixelWidthHeightRatio) {
        mFrame.setAspectRatio(height > 0 && width > 0 ? width * pixelWidthHeightRatio / height : ASPECT_RATIO_16_9);
    }

    private void release() {
        mPlayer.removeVideoListener(this);
        mPlayer.clearVideoTextureView(mTexture); // no-op when the full screen player already took the output back

        if (mRoot.getParent() != null) {
            ((ViewGroup) mRoot.getParent()).removeView(mRoot);
        }
    }

    private FrameLayout.LayoutParams createLayoutParams() {
        int width = getWidth();
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, getHeight(), Gravity.BOTTOM | Gravity.END);
        int margin = getMargin();
        params.setMargins(margin, margin, margin, margin);
        return params;
    }

    /**
     * Pivot that makes the mini player scaled by {@link #FULL_SCREEN_SCALE} cover exactly the whole screen
     */
    private void setFullScreenPivot() {
        DisplayMetrics metrics = mHost.getResources().getDisplayMetrics();
        mRoot.setPivotX((metrics.widthPixels - getMargin() - getWidth()) / (FULL_SCREEN_SCALE - 1));
        mRoot.setPivotY((metrics.heightPixels - getMargin() - getHeight()) / (FULL_SCREEN_SCALE - 1));
    }

    private int getWidth() {
        return (int) (mHost.getResources().getDisplayMetrics().widthPixels * WIDTH_RATIO);
    }

    private int getHeight() {
        return (int) (getWidth() / ASPECT_RATIO_16_9);
    }

    private int getMargin() {
        return (int) (MARGIN_DP * mHost.getResources().getDisplayMetrics().density);
    }

    @Nullable
    private static MiniPlayer find(View root) {
        ViewGroup content = root.findViewById(android.R.id.content);

        for (int i = 0; content != null && i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child.getTag() instanceof MiniPlayer) {
                return (MiniPlayer) child.getTag();
            }
        }

        return null;
    }

    @Nullable
    private static SimpleExoPlayer getMinimizedPlayer(Activity activity) {
        if (activity instanceof PlaybackActivity || !isEnabled(activity)) {
            return null;
        }

        PlaybackPresenter presenter = PlaybackPresenter.instance(activity);

        return presenter.isEngineBlocked() && presenter.getView() instanceof PlaybackFragment ?
                ((PlaybackFragment) presenter.getView()).getExoPlayer() : null;
    }
}
