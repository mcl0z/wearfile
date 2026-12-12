package com.wearfile.mcl.music;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.StaticLayout;
import android.text.Layout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;

public class LyricCascadeView extends View {

    public interface OnLyricSeekListener {
        void onSeekTo(long timeMs);
    }

    public interface OnEmptyClickListener {
        void onEmptyClick();
    }

    public static class LyricLine {
        private long time;
        private long endTime;
        private String text;
        private List<TimedWord> timedWords;

        public LyricLine(long time, String text) {
            this.time = time;
            this.endTime = time;
            this.text = text;
        }

        public LyricLine(long time, long endTime, String text, List<TimedWord> timedWords) {
            this.time = time;
            this.endTime = endTime;
            this.text = text;
            this.timedWords = timedWords;
        }

        public long getTime() { return time; }
        public void setTime(long time) { this.time = time; }
        public long getEndTime() { return endTime; }
        public void setEndTime(long endTime) { this.endTime = endTime; }
        public String getText() { return text; }
        public void setText(String text) { this.text = text; }
        public List<TimedWord> getTimedWords() { return timedWords; }
        public void setTimedWords(List<TimedWord> timedWords) { this.timedWords = timedWords; }
        public boolean hasTimedWords() { return timedWords != null && !timedWords.isEmpty(); }

        public static class TimedWord {
            private String text;
            private long startTime;
            private long endTime;

            public TimedWord(String text, long startTime, long endTime) {
                this.text = text;
                this.startTime = startTime;
                this.endTime = endTime;
            }

            public String getText() { return text; }
            public long getStartTime() { return startTime; }
            public long getEndTime() { return endTime; }
        }
    }

    private static final int ACTIVE_COLOR = Color.WHITE;
    private static final int NORMAL_COLOR = Color.parseColor("#B3FFFFFF");
    private static final int FADE_COLOR = Color.parseColor("#5CFFFFFF");
    private int mActiveColor = ACTIVE_COLOR;

    public void setActiveColor(int color) {
        mActiveColor = color;
        if (mHighlightPaint != null) {
            mHighlightPaint.setColor(color);
            invalidate();
        }
    }

    public void setLyricsFromApp(List<com.wearfile.mcl.music.LyricLine> lyrics) {
        setLyricsFromApp(lyrics, true);
    }

    public void setLyricsFromApp(List<com.wearfile.mcl.music.LyricLine> lyrics, boolean enableTranslation) {
        if (lyrics == null || lyrics.isEmpty()) {
            showMessage("暂无歌词");
            return;
        }
        List<LyricLine> internalList = new ArrayList<LyricLine>();
        for (com.wearfile.mcl.music.LyricLine l : lyrics) {
            if (l != null) {
                String fullText = l.getText();
                if (enableTranslation && l.getTranslation() != null && !l.getTranslation().trim().isEmpty()) {
                    fullText = l.getText() + "\n" + l.getTranslation();
                }
                List<LyricLine.TimedWord> words = null;
                if (l.getTimedWords() != null) {
                    words = new ArrayList<LyricLine.TimedWord>();
                    for (com.wearfile.mcl.music.TimedWord tw : l.getTimedWords()) {
                        words.add(new LyricLine.TimedWord(tw.getText(), tw.getStartTimeMs(), tw.getEndTimeMs()));
                    }
                }
                internalList.add(new LyricLine(l.getStartTimeMs(), l.getEndTimeMs(), fullText, words));
            }
        }
        setLyrics(internalList);
    }

    public void setCustomLyricConfig(float sizeSp, float lineGapDp, String fontFamily) {
        float baseSize = sizeSp > 0 ? sizeSp : 16f;
        mActiveTextSize = sp(baseSize);
        mNormalTextSize = sp(baseSize * 0.78f);
        float effectiveLineHeight = lineGapDp >= 30f ? lineGapDp : (48f + lineGapDp);
        mLineHeight = dp(effectiveLineHeight);

        Typeface tf = Typeface.DEFAULT;
        if ("monospace".equalsIgnoreCase(fontFamily)) {
            tf = Typeface.MONOSPACE;
        } else if ("sans-serif".equalsIgnoreCase(fontFamily)) {
            tf = Typeface.SANS_SERIF;
        } else if ("serif".equalsIgnoreCase(fontFamily)) {
            tf = Typeface.SERIF;
        }

        mTextPaint.setTextSize(mNormalTextSize);
        mTextPaint.setTypeface(tf);
        mHighlightPaint.setTextSize(mNormalTextSize);
        mHighlightPaint.setTypeface(tf);
        mHintPaint.setTypeface(tf);

        clearLockedWraps();
        invalidate();
    }

    private static final int MAX_LYRIC_LINES = 200;
    private static final int MAX_ANIMATORS = 50;
    private static final long INTRO_STEP_DELAY = 52L;
    private static final long INTRO_LINE_DURATION = 360L;
    private static final long EXIT_STEP_DELAY = 34L;
    private static final long EXIT_LINE_DURATION = 280L;
    private static final int ANIM_VISIBLE_RANGE = 5;
    private static final long WORD_FLOAT_RELEASE_MS = 360L;
    private static final long LINE_FLOAT_RELEASE_MS = 260L;
    private static final long POST_SWEEP_SETTLE_MS = 320L;

    private final TextPaint mTextPaint;
    private final TextPaint mHighlightPaint;
    private final TextPaint mHintPaint;
    private final float mDensity;
    private float mActiveTextSize;
    private float mNormalTextSize;
    private final float mSidePadding;
    private float mLineHeight;

    private final List<LyricLine> mLyrics = new ArrayList<LyricLine>();
    private final List<LineState> mStates = new ArrayList<LineState>();
    private final List<ValueAnimator> mAnimators = new ArrayList<ValueAnimator>();

    private String mHintText = "暂无歌词";
    private int mCurrentIndex = -1;
    private int mPlaybackIndex = -1;
    private boolean mHasLyrics = false;
    private boolean mIntroPlayed = false;
    private boolean mIsIntroAnimating = false;
    private boolean mEnableMultilineLayout = true;
    private boolean mIsUserDragging = false;
    private int mAnimationSession = 0;
    private boolean mPreviewEnabled = false;
    private boolean mPlaybackRunning = false;
    private boolean mHasTimedLyrics = false;
    private boolean mFrameLoopPosted = false;
    private long mCurrentTimeMs = 0L;
    private long mAnchorLyricTimeMs = 0L;
    private long mAnchorRealtimeMs = 0L;
    private long mLastFrameRealtimeMs = 0L;
    private float mLastTouchY = 0f;
    private float mTouchDownX = 0f;
    private float mTouchDownY = 0f;
    private boolean mIsDeterminingDirection = false;
    private boolean mIsVerticalDrag = false;
    private float mTouchSlop = 16f;
    private float mPreviewOffsetY = 0f;
    private OnLyricSeekListener mSeekListener;
    private OnEmptyClickListener mEmptyClickListener;
    private VelocityTracker mVelocityTracker;
    private Runnable mPendingExitEndRunnable;

    private static final float MIN_FLING_VELOCITY = 600f;
    private static final float MAX_FLING_OFFSET_LINES = 6f;

    private final Runnable mPreviewResetRunnable = new Runnable() {
        @Override
        public void run() {
            settleFromPreview();
        }
    };

    private final Runnable mFrameTicker = new Runnable() {
        @Override
        public void run() {
            mFrameLoopPosted = false;
            if (!mHasLyrics) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            float deltaSeconds;
            if (mLastFrameRealtimeMs <= 0L) {
                deltaSeconds = 0.016f;
            } else {
                deltaSeconds = Math.max(0.001f, Math.min(0.025f, (now - mLastFrameRealtimeMs) / 1000f));
            }
            mLastFrameRealtimeMs = now;
            if (mPlaybackRunning) {
                updateCurrentTimeInternal(getAnimatedTimeMs(), false);
                postInvalidateOnAnimationCompat();
            }
            if (!mIsIntroAnimating) {
                boolean changed = updateLineTransforms(deltaSeconds);
                if (changed && !mPlaybackRunning) {
                    postInvalidateOnAnimationCompat();
                }
            }
            ensureFrameLoop();
        }
    };

    public LyricCascadeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        mDensity = getResources().getDisplayMetrics().density;
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        int lyricSize = 16;
        float sizeRatio = lyricSize / 18f;

        mActiveTextSize = sp(lyricSize);
        mNormalTextSize = sp(lyricSize * 0.78f);
        boolean isRound = getResources().getConfiguration().isScreenRound();
        mSidePadding = isRound ? dp(26f) : dp(16f);
        mLineHeight = dp(64f * sizeRatio);
        mTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        mTextPaint.setTextAlign(Paint.Align.LEFT);
        mTextPaint.setTextSize(mNormalTextSize);
        mTextPaint.setColor(NORMAL_COLOR);

        mHighlightPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        mHighlightPaint.setTextAlign(Paint.Align.LEFT);
        mHighlightPaint.setTextSize(mNormalTextSize);
        mHighlightPaint.setColor(mActiveColor);
        mHighlightPaint.setFakeBoldText(true);
        mHighlightPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        mHighlightPaint.setStrokeWidth(dp(0.55f));

        mHintPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        mHintPaint.setColor(NORMAL_COLOR);
        mHintPaint.setTextAlign(Paint.Align.CENTER);
        mHintPaint.setTextSize(sp(15f * sizeRatio));
    }

    private float getTargetCenterX() {
        return getWidth() > 0 ? getWidth() / 2f : dp(160f);
    }

    public void showMessage(String text) {
        cancelAllAnimators();
        mHintText = TextUtils.isEmpty(text) ? "暂无歌词" : text;
        mHasLyrics = false;
        mCurrentIndex = -1;
        mPlaybackIndex = -1;
        mIntroPlayed = false;
        mIsIntroAnimating = false;
        mEnableMultilineLayout = true;
        mIsUserDragging = false;
        mPlaybackRunning = false;
        mHasTimedLyrics = false;
        mFrameLoopPosted = false;
        mPreviewOffsetY = 0f;
        mCurrentTimeMs = 0L;
        mAnchorLyricTimeMs = 0L;
        mAnchorRealtimeMs = 0L;
        mLastFrameRealtimeMs = 0L;
        removeCallbacks(mFrameTicker);
        releaseVelocityTracker();
        mLyrics.clear();
        mStates.clear();
        clearLockedWraps();
        invalidate();
    }

    public void setLyrics(List<LyricLine> lyrics) {
        boolean wasPlaybackRunning = mPlaybackRunning;
        cancelAllAnimators();
        mLyrics.clear();
        mStates.clear();
        clearLockedWraps();
        mCurrentIndex = -1;
        mPlaybackIndex = -1;
        mIntroPlayed = false;
        mIsIntroAnimating = false;
        mEnableMultilineLayout = true;
        mIsUserDragging = false;
        mPlaybackRunning = wasPlaybackRunning;
        mHasTimedLyrics = false;
        mFrameLoopPosted = false;
        mPreviewOffsetY = 0f;
        mCurrentTimeMs = 0L;
        mAnchorLyricTimeMs = 0L;
        mAnchorRealtimeMs = 0L;
        mLastFrameRealtimeMs = 0L;
        removeCallbacks(mFrameTicker);
        releaseVelocityTracker();

        if (lyrics == null || lyrics.isEmpty()) {
            showMessage("暂无歌词");
            return;
        }

        int limit = Math.min(lyrics.size(), MAX_LYRIC_LINES);
        for (int i = 0; i < limit; i++) {
            LyricLine line = lyrics.get(i);
            if (line != null && !TextUtils.isEmpty(line.getText())) {
                mLyrics.add(line);
                if (line.hasTimedWords()) {
                    mHasTimedLyrics = true;
                }
            }
        }
        if (mLyrics.isEmpty()) {
            showMessage("暂无歌词");
            return;
        }

        mHasLyrics = true;
        float topY = getViewportTopY();
        float windowStart = getWindowStartFloat(0f);
        for (int i = 0; i < mLyrics.size(); i++) {
            LineState state = new LineState();
            state.line = mLyrics.get(i);
            state.text = state.line.getText();
            state.index = i;
            float baseY = topY + ((i - windowStart) * mLineHeight);
            state.currentY = baseY;
            state.targetY = baseY;
            state.currentX = mSidePadding;
            state.targetX = mSidePadding;
            state.currentAlpha = 0f;
            state.targetAlpha = alphaForDistance(Math.abs(i - 0));
            state.currentScale = 1f;
            state.targetScale = 1f;
            state.currentHighlightAlpha = 0f;
            state.targetHighlightAlpha = 0f;
            state.posYSpring = new SpringValue(baseY, 0.9f, 15f, 90f);
            state.scaleSpring = new SpringValue(1f, 2f, 25f, 100f);
            state.alphaLinear = new LinearValue(0f, 0.22f);
            state.highlightLinear = new LinearValue(0f, 0.18f);
            mStates.add(state);
        }
        if (mHasTimedLyrics) {
            mAnchorRealtimeMs = SystemClock.elapsedRealtime();
            ensureFrameLoop();
        } else if (mPlaybackRunning) {
            mAnchorRealtimeMs = SystemClock.elapsedRealtime();
            ensureFrameLoop();
        }
        requestLayout();
        invalidate();
    }

    public void resetToCurrentPosition() {
        if (!mHasLyrics || mStates.isEmpty()) {
            return;
        }
        cancelAllAnimators();
        clearLockedWraps();
        mHandler.removeCallbacks(mPreviewResetRunnable);
        mIsUserDragging = false;
        mPreviewOffsetY = 0f;
        releaseVelocityTracker();
        if (mPlaybackIndex >= 0) {
            mCurrentIndex = mPlaybackIndex;
        }
        applyStaticLayout(mCurrentIndex >= 0 ? mCurrentIndex : 0, true);
    }

    public void playIntroAnimation() {
        playIntroAnimation(false);
    }

    public void prepareForIntroAnimation() {
        if (!mHasLyrics || mStates.isEmpty()) {
            return;
        }
        cancelAllAnimators();
        cancelPendingExitCallback();
        mAnimationSession++;
        mIntroPlayed = false;
        mIsIntroAnimating = false;
        mEnableMultilineLayout = true;

        int anchorIndex = mPlaybackIndex >= 0 ? mPlaybackIndex : (mCurrentIndex >= 0 ? mCurrentIndex : 0);
        mCurrentIndex = anchorIndex;

        final float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        final int visibleStart = Math.max(0, anchorIndex - ANIM_VISIBLE_RANGE);
        ensureStateLayoutMetrics();
        lockWrapsForIntro();

        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            int distance = Math.abs(i - anchorIndex);
            float targetY = resolveLineCenterY(i, (float) anchorIndex);
            float targetScale = distance == 0 ? 1.2f : (distance == 1 ? 1.08f : 1f);
            float targetAlpha = alphaForDistance(distance);
            float introOffsetY = distance == 0 ? 0f : (i < anchorIndex ? -dp(4f) : dp(4f));
            float startX = width + dp(48f) + ((i - visibleStart) * dp(10f));

            state.targetY = targetY;
            state.targetX = mSidePadding;
            state.targetAlpha = targetAlpha;
            state.targetScale = targetScale;
            state.currentY = targetY + introOffsetY;
            state.currentX = startX;
            state.currentAlpha = 0f;
            state.currentScale = distance == 0 ? 1.08f : 1f;
            state.currentHighlightAlpha = 0f;
            state.targetHighlightAlpha = 0f;

            if (state.posYSpring != null) {
                state.posYSpring.setPosition(state.currentY);
            }
            if (state.scaleSpring != null) {
                state.scaleSpring.setPosition(state.currentScale);
            }
            if (state.alphaLinear != null) {
                state.alphaLinear.setPosition(state.currentAlpha);
            }
            if (state.highlightLinear != null) {
                state.highlightLinear.setPosition(state.currentHighlightAlpha);
            }
        }
        invalidate();
    }

    public void setOnLyricSeekListener(OnLyricSeekListener listener) {
        mSeekListener = listener;
    }

    public void setOnEmptyClickListener(OnEmptyClickListener listener) {
        mEmptyClickListener = listener;
    }

    public void setPreviewEnabled(boolean enabled) {
        if (mPreviewEnabled == enabled) {
            return;
        }
        mPreviewEnabled = enabled;
        if (!enabled) {
            cancelPreviewInteraction();
        }
    }

    public void playIntroAnimation(boolean force) {
        if (!mHasLyrics || mStates.isEmpty()) {
            return;
        }
        if (mIntroPlayed && !force) {
            return;
        }
        cancelAllAnimators();
        cancelPendingExitCallback();
        mAnimationSession++;
        final int session = mAnimationSession;
        mIntroPlayed = true;
        mIsIntroAnimating = true;
        mEnableMultilineLayout = true;

        final float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        final int anchorIndex = mCurrentIndex >= 0 ? mCurrentIndex : 0;
        final int visibleStart = Math.max(0, anchorIndex - ANIM_VISIBLE_RANGE);
        final int visibleEnd = Math.min(mStates.size() - 1, anchorIndex + ANIM_VISIBLE_RANGE);
        final long stepDelay = INTRO_STEP_DELAY;
        final long duration = INTRO_LINE_DURATION;
        final long maxDelay = Math.max(0, visibleEnd - visibleStart) * stepDelay;
        ensureStateLayoutMetrics();
        lockWrapsForIntro();

        boolean continueFromCurrentState = force && hasVisibleLyricState();

        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            int distance = Math.abs(i - anchorIndex);
            float targetY = resolveLineCenterY(i, (float) anchorIndex);
            float targetScale = distance == 0 ? 1.2f : (distance == 1 ? 1.08f : 1f);
            float targetAlpha = alphaForDistance(distance);
            float introOffsetY = distance == 0 ? 0f : (i < anchorIndex ? -dp(4f) : dp(4f));
            float startX = width + dp(48f) + ((i - visibleStart) * dp(10f));

            state.targetY = targetY;
            state.targetX = mSidePadding;
            state.targetAlpha = targetAlpha;
            state.targetScale = targetScale;

            if (!continueFromCurrentState) {
                state.currentY = targetY + introOffsetY;
                state.currentX = startX;
                state.currentAlpha = 0f;
                state.currentScale = distance == 0 ? 1.08f : 1f;
            }
        }

        final ArrayList<Float> startXList = new ArrayList<Float>();
        final ArrayList<Float> startYList = new ArrayList<Float>();
        final ArrayList<Float> startAlphaList = new ArrayList<Float>();
        final ArrayList<Float> startScaleList = new ArrayList<Float>();
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            startXList.add(Float.valueOf(state.currentX));
            startYList.add(Float.valueOf(state.currentY));
            startAlphaList.add(Float.valueOf(state.currentAlpha));
            startScaleList.add(Float.valueOf(state.currentScale));
        }

        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration + maxDelay);
        animator.setInterpolator(null);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float globalPlayTime = animation.getAnimatedFraction() * (duration + maxDelay);
                for (int i = 0; i < mStates.size(); i++) {
                    LineState state = mStates.get(i);
                    int clampedIndex = Math.max(visibleStart, Math.min(i, visibleEnd));
                    long lineDelay = Math.max(0, clampedIndex - visibleStart) * stepDelay;
                    float local = clamp01((globalPlayTime - lineDelay) / (float) duration);
                    float eased = easeInOutCubic(local);
                    state.currentX = lerp(startXList.get(i).floatValue(), state.targetX, eased);
                    state.currentY = lerp(startYList.get(i).floatValue(), state.targetY, eased);
                    state.currentAlpha = lerp(startAlphaList.get(i).floatValue(), state.targetAlpha, eased);
                    state.currentScale = lerp(startScaleList.get(i).floatValue(), state.targetScale, eased);
                    boolean timedActive = isTimedLineActive(state.line);
                    int distance = Math.abs(i - anchorIndex);
                    state.currentHighlightAlpha = resolveHighlightAlpha(state.line, timedActive, distance);
                }
                invalidate();
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (session != mAnimationSession) {
                    return;
                }
                mIsIntroAnimating = false;
                for (int i = 0; i < mStates.size(); i++) {
                    LineState state = mStates.get(i);
                    state.currentX = state.targetX;
                    state.currentY = state.targetY;
                    state.currentAlpha = state.targetAlpha;
                    state.currentScale = state.targetScale;
                    if (state.posYSpring != null) {
                        state.posYSpring.setPosition(state.currentY);
                    }
                    if (state.scaleSpring != null) {
                        state.scaleSpring.setPosition(state.currentScale);
                    }
                    if (state.alphaLinear != null) {
                        state.alphaLinear.setPosition(state.currentAlpha);
                    }
                    if (state.highlightLinear != null) {
                        state.highlightLinear.setPosition(state.currentHighlightAlpha);
                    }
                }
                clearLockedWraps();
                if (mPlaybackIndex >= 0) {
                    animateToIndex(mPlaybackIndex);
                    return;
                }
                invalidate();
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                if (session != mAnimationSession) {
                    return;
                }
                mIsIntroAnimating = false;
                clearLockedWraps();
            }
        });
        mAnimators.add(animator);
        animator.start();

        ensureFrameLoop();
    }

    public void playExitAnimation(final OnLyricAnimationEndListener listener) {
        if (!mHasLyrics || mStates.isEmpty()) {
            if (listener != null) {
                listener.onAnimationEnd();
            }
            return;
        }
        mCurrentTimeMs = getAnimatedTimeMs();
        removeCallbacks(mFrameTicker);
        mFrameLoopPosted = false;
        cancelAllAnimators();
        cancelPendingExitCallback();
        mAnimationSession++;
        mEnableMultilineLayout = true;
        freezeCurrentLayoutState();
        lockWrapsForExit();

        final float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        final float endX = width + dp(80f);
        int anchorIndex = mCurrentIndex >= 0 ? mCurrentIndex : 0;
        int visibleStart = Math.max(0, anchorIndex - ANIM_VISIBLE_RANGE);
        int visibleEnd = Math.min(mStates.size() - 1, anchorIndex + ANIM_VISIBLE_RANGE);
        long maxDelay = 0L;

        for (int i = 0; i < mStates.size(); i++) {
            final LineState state = mStates.get(i);
            final float startX = state.currentX;
            final float startAlpha = state.currentAlpha;
            int clampedIndex = Math.max(visibleStart, Math.min(i, visibleEnd));
            long delay = Math.abs(clampedIndex - anchorIndex) * EXIT_STEP_DELAY;
            if (delay > maxDelay) {
                maxDelay = delay;
            }

            ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(EXIT_LINE_DURATION);
            animator.setStartDelay(delay);
            animator.setInterpolator(null);

            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    float t = animation.getAnimatedFraction();
                    float eased = easeInOutCubic(t);
                    state.currentX = lerp(startX, endX, eased);
                    state.currentAlpha = lerp(startAlpha, 0f, eased);
                    invalidate();
                }
            });

            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    state.currentX = endX;
                    state.currentAlpha = 0f;
                    invalidate();
                }
            });

            mAnimators.add(animator);
            animator.start();
        }

        if (listener != null) {
            long totalDuration = EXIT_LINE_DURATION + maxDelay + 20L;
            mPendingExitEndRunnable = new Runnable() {
                @Override
                public void run() {
                    mPendingExitEndRunnable = null;
                    listener.onAnimationEnd();
                }
            };
            mHandler.postDelayed(mPendingExitEndRunnable, totalDuration);
        }
    }

    private void cancelPendingExitCallback() {
        if (mPendingExitEndRunnable != null) {
            mHandler.removeCallbacks(mPendingExitEndRunnable);
            mPendingExitEndRunnable = null;
        }
    }

    private void freezeCurrentLayoutState() {
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state == null) {
                continue;
            }
            state.targetX = state.currentX;
            state.targetY = state.currentY;
            state.targetAlpha = state.currentAlpha;
            state.targetScale = state.currentScale;
            state.targetHighlightAlpha = state.currentHighlightAlpha;
            if (state.posYSpring != null) {
                state.posYSpring.setPosition(state.currentY);
            }
            if (state.scaleSpring != null) {
                state.scaleSpring.setPosition(state.currentScale);
            }
            if (state.alphaLinear != null) {
                state.alphaLinear.setPosition(state.currentAlpha);
            }
            if (state.highlightLinear != null) {
                state.highlightLinear.setPosition(state.currentHighlightAlpha);
            }
        }
    }

    private void lockWrapsForIntro() {
        float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state == null) {
                continue;
            }
            float targetScale = state.targetScale <= 0f ? 1f : state.targetScale;
            state.lockedWrapWidth = Math.max(dp(80f), (width - (mSidePadding * 2f)) / targetScale);
        }
    }

    private void lockWrapsForExit() {
        float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state == null) {
                continue;
            }
            float currentScale = state.currentScale <= 0f ? 1f : state.currentScale;
            state.lockedWrapWidth = Math.max(dp(80f), (width - (mSidePadding * 2f)) / currentScale);
        }
    }

    private void clearLockedWraps() {
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state != null) {
                state.lockedWrapWidth = 0f;
            }
        }
    }

    private boolean hasVisibleLyricState() {
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state.currentAlpha > 0.01f) {
                return true;
            }
        }
        return false;
    }

    public long getIntroAnimationTotalDuration() {
        if (!mHasLyrics || mStates.isEmpty()) {
            return INTRO_LINE_DURATION;
        }
        int anchorIndex = mCurrentIndex >= 0 ? mCurrentIndex : 0;
        int visibleStart = Math.max(0, anchorIndex - ANIM_VISIBLE_RANGE);
        int visibleEnd = Math.min(mStates.size() - 1, anchorIndex + ANIM_VISIBLE_RANGE);
        return INTRO_LINE_DURATION + Math.max(0, visibleEnd - visibleStart) * INTRO_STEP_DELAY;
    }

    public long getExitAnimationTotalDuration() {
        if (!mHasLyrics || mStates.isEmpty()) {
            return EXIT_LINE_DURATION;
        }
        int anchorIndex = mCurrentIndex >= 0 ? mCurrentIndex : 0;
        int visibleStart = Math.max(0, anchorIndex - ANIM_VISIBLE_RANGE);
        int visibleEnd = Math.min(mStates.size() - 1, anchorIndex + ANIM_VISIBLE_RANGE);
        long maxDelay = Math.max(anchorIndex - visibleStart, visibleEnd - anchorIndex) * EXIT_STEP_DELAY;
        return EXIT_LINE_DURATION + maxDelay + 20L;
    }

    public boolean hasLyricsContent() {
        return mHasLyrics && !mStates.isEmpty();
    }

    private android.os.Handler mHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    public void setCurrentTime(long timeMs) {
        if (!mHasLyrics || mLyrics.isEmpty()) {
            return;
        }
        mAnchorLyricTimeMs = timeMs;
        mAnchorRealtimeMs = SystemClock.elapsedRealtime();
        updateCurrentTimeInternal(timeMs, true);
        if (mPlaybackRunning) {
            ensureFrameLoop();
        }
    }

    public void setPlaybackRunning(boolean running) {
        if (mPlaybackRunning == running) {
            if (running) {
                ensureFrameLoop();
            }
            return;
        }
        if (!running) {
            mCurrentTimeMs = getAnimatedTimeMs();
            removeCallbacks(mFrameTicker);
            mFrameLoopPosted = false;
            mLastFrameRealtimeMs = 0L;
        } else {
            mPlaybackRunning = true;
            mAnchorLyricTimeMs = mCurrentTimeMs;
            mAnchorRealtimeMs = SystemClock.elapsedRealtime();
            mLastFrameRealtimeMs = mAnchorRealtimeMs;
            ensureFrameLoop();
            return;
        }
        mPlaybackRunning = running;
    }

    private void updateCurrentTimeInternal(long timeMs, boolean allowInvalidate) {
        mCurrentTimeMs = timeMs;
        int index = findCurrentLine(timeMs);
        if (index < 0) {
            index = 0;
        }
        mPlaybackIndex = index;
        if (!mIntroPlayed) {
            mCurrentIndex = index;
            if (mHasTimedLyrics) {
                if (allowInvalidate) {
                    invalidate();
                } else {
                    postInvalidateOnAnimationCompat();
                }
            }
            return;
        }
        if (mIsIntroAnimating) {
            if (mHasTimedLyrics) {
                refreshCurrentHighlightTarget();
                if (allowInvalidate) {
                    invalidate();
                } else {
                    postInvalidateOnAnimationCompat();
                }
            }
            return;
        }
        if (mIsUserDragging) {
            return;
        }
        if (index != mCurrentIndex) {
            animateToIndex(index);
            return;
        }
        if (mHasTimedLyrics) {
            refreshCurrentHighlightTarget();
            if (allowInvalidate) {
                invalidate();
            } else {
                postInvalidateOnAnimationCompat();
            }
        }
    }

    private long getAnimatedTimeMs() {
        if (!mPlaybackRunning) {
            return mCurrentTimeMs;
        }
        long elapsed = SystemClock.elapsedRealtime() - mAnchorRealtimeMs;
        return mAnchorLyricTimeMs + Math.max(0L, elapsed);
    }

    private void ensureFrameLoop() {
        boolean needsPlaybackFrames = mPlaybackRunning && mHasLyrics;
        boolean needsAnimationFrames = hasActiveLineAnimations();
        boolean needsIntroFrames = mIsIntroAnimating;
        boolean needsTimedFrames = mHasTimedLyrics && mIntroPlayed;
        if (mFrameLoopPosted || !mHasLyrics || (!needsPlaybackFrames && !needsAnimationFrames && !needsIntroFrames && !needsTimedFrames)) {
            return;
        }
        mFrameLoopPosted = true;
        if (android.os.Build.VERSION.SDK_INT >= 16) {
            postOnAnimation(mFrameTicker);
        } else {
            postDelayed(mFrameTicker, 16L);
        }
    }

    private boolean updateLineTransforms(float deltaSeconds) {
        boolean changed = false;
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state.posYSpring == null || state.scaleSpring == null
                    || state.alphaLinear == null || state.highlightLinear == null) {
                continue;
            }
            state.posYSpring.update(deltaSeconds);
            state.scaleSpring.update(deltaSeconds);
            state.alphaLinear.update(deltaSeconds);
            state.highlightLinear.update(deltaSeconds);

            float newY = state.posYSpring.getCurrentPosition();
            float newScale = state.scaleSpring.getCurrentPosition();
            float newAlpha = state.alphaLinear.getCurrentPosition();
            float newHighlight = state.highlightLinear.getCurrentPosition();

            if (Math.abs(newY - state.currentY) > 0.01f
                    || Math.abs(newScale - state.currentScale) > 0.001f
                    || Math.abs(newAlpha - state.currentAlpha) > 0.001f
                    || Math.abs(newHighlight - state.currentHighlightAlpha) > 0.001f) {
                changed = true;
            }
            state.currentY = newY;
            state.currentScale = newScale;
            state.currentAlpha = newAlpha;
            state.currentHighlightAlpha = newHighlight;
        }
        return changed;
    }

    private void ensureStateLayoutMetrics() {
        if (mStates.isEmpty()) {
            return;
        }
        float availableWidth = getContentWidth();
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state == null) {
                continue;
            }
            if (Math.abs(state.cachedMeasureWidth - availableWidth) < 1f && state.layoutHeight > 0f) {
                continue;
            }
            state.cachedMeasureWidth = availableWidth;
            state.layoutHeight = Math.max(mLineHeight + dp(14f), measureLineLayoutHeight(state, availableWidth) + dp(22f));
        }
    }

    private float getContentWidth() {
        float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(80f), width - (mSidePadding * 2f));
    }

    private float measureLineLayoutHeight(LineState state, float availableWidth) {
        if (state == null || state.text == null) {
            return mLineHeight;
        }
        if (state.line != null && state.line.hasTimedWords()) {
            return measureTimedLineHeight(state.text, availableWidth);
        }
        if (mEnableMultilineLayout) {
            StaticLayout layout = new StaticLayout(
                    state.text,
                    mTextPaint,
                    Math.max(1, (int) availableWidth),
                    Layout.Alignment.ALIGN_CENTER,
                    1.08f,
                    dp(2f),
                    true);
            return layout.getHeight();
        }
        Paint.FontMetrics metrics = mTextPaint.getFontMetrics();
        return metrics.descent - metrics.ascent;
    }

    private float measureTimedLineHeight(String text, float availableWidth) {
        int lineBreak = text.indexOf('\n');
        String translationText = lineBreak >= 0 ? text.substring(lineBreak + 1).trim() : "";
        Paint.FontMetrics metrics = mTextPaint.getFontMetrics();
        float primaryHeight = metrics.descent - metrics.ascent;
        int primaryLineCount = countWrappedTimedLines(text, availableWidth);
        float lineGap = dp(4f);
        float totalHeight = (primaryHeight * primaryLineCount) + (Math.max(0, primaryLineCount - 1) * lineGap);
        if (translationText.length() > 0) {
            totalHeight += primaryHeight + dp(6f);
        }
        return Math.max(mLineHeight, totalHeight);
    }

    private int countWrappedTimedLines(String text, float availableWidth) {
        if (availableWidth <= 0f) {
            return 1;
        }
        int count = 1;
        float cursorX = 0f;
        String primaryText = text;
        int lineBreak = text.indexOf('\n');
        if (lineBreak >= 0) {
            primaryText = text.substring(0, lineBreak);
        }
        String[] segments = primaryText.split(" ");
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            if (segment.length() == 0) {
                continue;
            }
            String renderedWord = i == segments.length - 1 ? segment : segment + " ";
            float wordWidth = mTextPaint.measureText(renderedWord);
            if (cursorX > 0f && cursorX + wordWidth > availableWidth) {
                count++;
                cursorX = 0f;
            }
            cursorX += wordWidth;
        }
        return Math.max(1, count);
    }

    private float resolveLineCenterY(int lineIndex, float focusIndex) {
        ensureStateLayoutMetrics();
        float screenCenterY = (getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels) / 2f;
        if (mStates.isEmpty() || lineIndex < 0 || lineIndex >= mStates.size()) {
            return screenCenterY;
        }

        int k = (int) Math.floor(focusIndex);
        float f = focusIndex - k;
        k = Math.max(0, Math.min(mStates.size() - 1, k));

        float currentSlotHeight = getLineSlotHeight(k);
        float nextSlotHeight = (k + 1 < mStates.size()) ? getLineSlotHeight(k + 1) : currentSlotHeight;
        float kCenterY = screenCenterY - (f * (currentSlotHeight + nextSlotHeight) * 0.5f);

        if (lineIndex == k) {
            return kCenterY;
        } else if (lineIndex > k) {
            float cursor = kCenterY + (currentSlotHeight * 0.5f);
            for (int i = k + 1; i < lineIndex; i++) {
                cursor += getLineSlotHeight(i);
            }
            return cursor + (getLineSlotHeight(lineIndex) * 0.5f);
        } else {
            float cursor = kCenterY - (currentSlotHeight * 0.5f);
            for (int i = k - 1; i > lineIndex; i--) {
                cursor -= getLineSlotHeight(i);
            }
            return cursor - (getLineSlotHeight(lineIndex) * 0.5f);
        }
    }

    private float getLineSlotHeight(int lineIndex) {
        if (lineIndex < 0 || lineIndex >= mStates.size()) {
            return mLineHeight;
        }
        LineState state = mStates.get(lineIndex);
        if (state == null || state.layoutHeight <= 0f) {
            return mLineHeight;
        }
        return state.layoutHeight;
    }

    private boolean hasActiveLineAnimations() {
        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            if (state.posYSpring != null && !state.posYSpring.arrived()) {
                return true;
            }
            if (state.scaleSpring != null && !state.scaleSpring.arrived()) {
                return true;
            }
            if (state.alphaLinear != null && !state.alphaLinear.arrived()) {
                return true;
            }
            if (state.highlightLinear != null && !state.highlightLinear.arrived()) {
                return true;
            }
        }
        return false;
    }

    private void applyStaticLayout(int focusIndex, boolean allowInvalidate) {
        if (!mHasLyrics || mStates.isEmpty()) {
            return;
        }
        if (focusIndex < 0) {
            focusIndex = 0;
        } else if (focusIndex >= mStates.size()) {
            focusIndex = mStates.size() - 1;
        }
        mCurrentIndex = focusIndex;
        ensureStateLayoutMetrics();

        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            int distance = Math.abs(i - focusIndex);
            boolean timedActive = isTimedLineActive(state.line);
            float targetY = resolveLineCenterY(i, (float) focusIndex);
            float targetScale = scaleForDistance(distance);
            float targetAlpha = alphaForDistance(distance);
            if (timedActive && distance == 1) {
                targetScale = Math.max(targetScale, 1.1f);
                targetAlpha = Math.max(targetAlpha, 0.9f);
            }

            state.currentY = targetY;
            state.targetY = targetY;
            state.currentX = mSidePadding;
            state.targetX = mSidePadding;
            state.currentScale = targetScale;
            state.targetScale = targetScale;
            state.currentAlpha = targetAlpha;
            state.targetAlpha = targetAlpha;
            state.currentHighlightAlpha = resolveHighlightAlpha(state.line, timedActive, distance);
            state.targetHighlightAlpha = state.currentHighlightAlpha;
            state.posYSpring.setPosition(targetY);
            state.scaleSpring.setPosition(targetScale);
            state.alphaLinear.setPosition(targetAlpha);
            state.highlightLinear.setPosition(state.currentHighlightAlpha);
        }

        if (allowInvalidate) {
            invalidate();
        } else {
            postInvalidateOnAnimationCompat();
        }
    }

    private void postInvalidateOnAnimationCompat() {
        if (android.os.Build.VERSION.SDK_INT >= 16) {
            postInvalidateOnAnimation();
        } else {
            invalidate();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!mPreviewEnabled || !mHasLyrics || mStates.isEmpty() || !mIntroPlayed) {
            if (!mHasLyrics && event.getAction() == MotionEvent.ACTION_UP && mEmptyClickListener != null) {
                mEmptyClickListener.onEmptyClick();
                performClick();
                return true;
            }
            return super.onTouchEvent(event);
        }
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                cancelAllAnimators();
                mHandler.removeCallbacks(mPreviewResetRunnable);
                ensureVelocityTracker();
                mVelocityTracker.clear();
                mVelocityTracker.addMovement(event);
                mTouchDownX = event.getX();
                mTouchDownY = event.getY();
                mLastTouchY = event.getY();
                mIsUserDragging = false;
                mIsVerticalDrag = false;
                mIsDeterminingDirection = true;
                return true;

            case MotionEvent.ACTION_MOVE:
                if (mVelocityTracker != null) {
                    mVelocityTracker.addMovement(event);
                }
                float dx = Math.abs(event.getX() - mTouchDownX);
                float dy = Math.abs(event.getY() - mTouchDownY);

                if (mIsDeterminingDirection) {
                    if (dx > mTouchSlop && dx > dy * 1.1f) {
                        mIsDeterminingDirection = false;
                        mIsVerticalDrag = false;
                        mIsUserDragging = false;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        return false;
                    } else if (dy > mTouchSlop && dy > dx) {
                        mIsDeterminingDirection = false;
                        mIsVerticalDrag = true;
                        mIsUserDragging = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                }

                if (mIsVerticalDrag) {
                    float deltaY = event.getY() - mLastTouchY;
                    mLastTouchY = event.getY();
                    mPreviewOffsetY = clampPreviewOffset(mPreviewOffsetY + deltaY);
                    applyPreviewLayout();
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                float totalDeltaY = event.getY() - mTouchDownY;
                float totalDeltaX = event.getX() - mTouchDownX;
                float yVelocity = 0f;
                if (mVelocityTracker != null) {
                    mVelocityTracker.addMovement(event);
                    mVelocityTracker.computeCurrentVelocity(1000);
                    yVelocity = mVelocityTracker.getYVelocity();
                }
                mLastTouchY = 0f;
                mHandler.removeCallbacks(mPreviewResetRunnable);

                if (event.getAction() == MotionEvent.ACTION_UP) {
                    if (mIsVerticalDrag) {
                        if (Math.abs(totalDeltaY) < dp(10f)) {
                            releaseVelocityTracker();
                            performPreviewSeek(findNearestLineIndex(event.getY()));
                        } else {
                            startPreviewFling(yVelocity);
                        }
                    } else if (Math.abs(totalDeltaX) < mTouchSlop && Math.abs(totalDeltaY) < mTouchSlop) {
                        releaseVelocityTracker();
                        performPreviewSeek(findNearestLineIndex(event.getY()));
                    }
                } else {
                    if (mIsVerticalDrag) {
                        settleFromPreview();
                    }
                }

                mIsDeterminingDirection = false;
                mIsVerticalDrag = false;
                mIsUserDragging = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private int findCurrentLine(long timeMs) {
        int left = 0;
        int right = mLyrics.size() - 1;
        while (left <= right) {
            int mid = (left + right) / 2;
            if (mLyrics.get(mid).getTime() <= timeMs) {
                left = mid + 1;
            } else {
                right = mid - 1;
            }
        }
        return right;
    }

    private void animateToIndex(int newIndex) {
        mCurrentIndex = newIndex;
        if (mStates.isEmpty()) {
            return;
        }
        ensureStateLayoutMetrics();
        int visibleCapacity = getVisibleLineCapacity();
        int visibleStartIndex = Math.max(0, newIndex - visibleCapacity / 2);
        int windowEndIndex = Math.min(mStates.size() - 1, newIndex + visibleCapacity / 2);
        float delaySeconds = 0f;
        float baseDelaySeconds = 0.05f;
        float screenCenterY = (getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels) / 2f;

        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            int distance = Math.abs(i - newIndex);
            boolean timedActive = isTimedLineActive(state.line);

            float targetY = resolveLineCenterY(i, (float) newIndex);
            float targetScale = distance == 0 ? 1.2f : (distance == 1 ? 1.08f : 1f);
            float targetAlpha = alphaForDistance(distance);
            if (timedActive && distance == 1) {
                targetScale = Math.max(targetScale, 1.1f);
                targetAlpha = Math.max(targetAlpha, 0.9f);
            }

            final float startY = state.currentY;
            final float startScale = state.currentScale;
            final float startAlpha = state.currentAlpha;
            final float startHighlightAlpha = state.currentHighlightAlpha;

            state.targetY = targetY;
            state.targetScale = targetScale;
            state.targetAlpha = targetAlpha;
            state.targetHighlightAlpha = resolveHighlightAlpha(state.line, timedActive, distance);

            float stateDelay = 0f;
            if (i >= visibleStartIndex && i <= windowEndIndex) {
                stateDelay = delaySeconds;
            }

            if (Math.abs(targetY - startY) < 1f) {
                state.posYSpring.setPosition(targetY);
            } else {
                configureLineSpring(state, Math.abs(targetY - startY));
                state.posYSpring.setTargetPosition(targetY, stateDelay);
            }
            state.scaleSpring.setTargetPosition(targetScale, 0f);
            state.alphaLinear.setTargetPosition(targetAlpha, stateDelay);
            state.highlightLinear.setTargetPosition(state.targetHighlightAlpha, 0f);

            if (i >= visibleStartIndex && i <= windowEndIndex && targetY >= screenCenterY) {
                delaySeconds += baseDelaySeconds;
                if (i >= newIndex) {
                    baseDelaySeconds /= 1.05f;
                }
            }
        }
        mLastFrameRealtimeMs = SystemClock.elapsedRealtime();
        ensureFrameLoop();
        invalidate();
    }

    private void configureLineSpring(LineState state, float moveDistance) {
        if (state == null || state.posYSpring == null) {
            return;
        }
        if (moveDistance <= mLineHeight * 0.55f) {
            state.posYSpring.setParams(0.8f, 9.2f, 132f);
        } else if (moveDistance <= mLineHeight * 1.1f) {
            state.posYSpring.setParams(0.84f, 10.8f, 118f);
        } else {
            state.posYSpring.setParams(0.88f, 12.8f, 104f);
        }
    }

    private void applyPreviewLayout() {
        float previewCenter = mCurrentIndex - (mPreviewOffsetY / mLineHeight);
        ensureStateLayoutMetrics();

        for (int i = 0; i < mStates.size(); i++) {
            LineState state = mStates.get(i);
            float distance = Math.abs(i - previewCenter);
            boolean timedActive = isTimedLineActive(state.line);
            state.currentY = resolveLineCenterY(i, previewCenter);
            state.targetY = state.currentY;
            state.currentX = mSidePadding;
            state.targetX = mSidePadding;
            state.currentScale = scaleForDistance(distance);
            state.targetScale = state.currentScale;
            state.currentAlpha = alphaForDistance(distance);
            if (timedActive && distance <= 1.2f) {
                state.currentScale = Math.max(state.currentScale, 1.08f);
                state.targetScale = state.currentScale;
                state.currentAlpha = Math.max(state.currentAlpha, 0.88f);
            }
            state.targetAlpha = state.currentAlpha;
            state.currentHighlightAlpha = resolveHighlightAlpha(state.line, timedActive, distance <= 1.2f ? 1 : (int) Math.ceil(distance));
            state.targetHighlightAlpha = state.currentHighlightAlpha;
            if (state.posYSpring != null) {
                state.posYSpring.setPosition(state.currentY);
            }
            if (state.scaleSpring != null) {
                state.scaleSpring.setPosition(state.currentScale);
            }
            if (state.alphaLinear != null) {
                state.alphaLinear.setPosition(state.currentAlpha);
            }
            if (state.highlightLinear != null) {
                state.highlightLinear.setPosition(state.currentHighlightAlpha);
            }
        }
        invalidate();
    }

    private float resolveHighlightAlpha(LyricLine line, boolean timedActive, int distance) {
        if (line == null || !line.hasTimedWords()) {
            return 0f;
        }
        if (timedActive) {
            return 1f;
        }
        if (distance == 1 && mCurrentTimeMs > line.getEndTime()) {
            long fadeWindow = 520L;
            float fade = 1f - clamp01((mCurrentTimeMs - line.getEndTime()) / (float) fadeWindow);
            return Math.max(0f, fade);
        }
        return 0f;
    }

    private void settleFromPreview() {
        if (!mIsUserDragging && Math.abs(mPreviewOffsetY) < 0.5f) {
            return;
        }
        mIsUserDragging = false;
        mPreviewOffsetY = 0f;
        releaseVelocityTracker();
        if (mPlaybackIndex >= 0) {
            animateToIndex(mPlaybackIndex);
        } else if (mCurrentIndex >= 0) {
            animateToIndex(mCurrentIndex);
        }
    }

    public void cancelPreviewInteraction() {
        mHandler.removeCallbacks(mPreviewResetRunnable);
        cancelAllAnimators();
        mIsUserDragging = false;
        mPreviewOffsetY = 0f;
        mLastTouchY = 0f;
        mTouchDownY = 0f;
        releaseVelocityTracker();
        if (mHasLyrics && !mStates.isEmpty()) {
            if (mPlaybackIndex >= 0) {
                mCurrentIndex = mPlaybackIndex;
            }
            resetToCurrentPosition();
        }
    }

    private void startPreviewFling(float yVelocity) {
        releaseVelocityTracker();
        if (Math.abs(yVelocity) < MIN_FLING_VELOCITY) {
            mHandler.postDelayed(mPreviewResetRunnable, 900L);
            return;
        }

        final float startOffset = mPreviewOffsetY;
        float extraOffset = (yVelocity / 2400f) * mLineHeight;
        float maxExtraOffset = MAX_FLING_OFFSET_LINES * mLineHeight;
        if (extraOffset > maxExtraOffset) {
            extraOffset = maxExtraOffset;
        } else if (extraOffset < -maxExtraOffset) {
            extraOffset = -maxExtraOffset;
        }
        final float endOffset = clampPreviewOffset(startOffset + extraOffset);

        if (Math.abs(endOffset - startOffset) < 1f) {
            mHandler.postDelayed(mPreviewResetRunnable, 900L);
            return;
        }

        ValueAnimator animator = ValueAnimator.ofFloat(startOffset, endOffset);
        animator.setDuration(420L);
        animator.setInterpolator(null);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float t = animation.getAnimatedFraction();
                float eased = 1f - (float) Math.pow(1f - t, 3);
                mPreviewOffsetY = lerp(startOffset, endOffset, eased);
                applyPreviewLayout();
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                mHandler.postDelayed(mPreviewResetRunnable, 900L);
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                mHandler.postDelayed(mPreviewResetRunnable, 900L);
            }
        });
        mAnimators.add(animator);
        animator.start();
    }

    private void performPreviewSeek(int index) {
        mIsUserDragging = false;
        mPreviewOffsetY = 0f;
        if (index < 0 || index >= mLyrics.size()) {
            settleFromPreview();
            return;
        }
        mPlaybackIndex = index;
        if (mSeekListener != null) {
            mSeekListener.onSeekTo(mLyrics.get(index).getTime());
        }
        animateToIndex(index);
    }

    private int findNearestLineIndex(float touchY) {
        if (mStates.isEmpty()) {
            return -1;
        }
        int nearestIndex = -1;
        float nearestDistance = Float.MAX_VALUE;
        for (int i = 0; i < mStates.size(); i++) {
            float distance = Math.abs(mStates.get(i).currentY - touchY);
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestIndex = i;
            }
        }
        return nearestIndex;
    }

    private float clampPreviewOffset(float offsetY) {
        if (mStates.isEmpty()) {
            return 0f;
        }
        float minOffset = (mCurrentIndex - (mStates.size() - 1)) * mLineHeight;
        float maxOffset = mCurrentIndex * mLineHeight;
        if (offsetY < minOffset) return minOffset;
        if (offsetY > maxOffset) return maxOffset;
        return offsetY;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            clearLockedWraps();
            applyStaticLayout(mCurrentIndex >= 0 ? mCurrentIndex : 0, false);
            resetToCurrentPosition();
        }
    }

    private float getViewportTopY() {
        float height = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        int pinned = getPinnedRowIndex();
        float topY = (height / 2f) - ((pinned + 0.5f) * mLineHeight);
        return Math.max(dp(8f), topY);
    }

    private int getVisibleLineCapacity() {
        float height = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        float availableHeight = height - dp(32f);
        return Math.max(3, (int) Math.floor(availableHeight / mLineHeight));
    }

    private int getPinnedRowIndex() {
        int visibleCapacity = getVisibleLineCapacity();
        if (visibleCapacity <= 3) {
            return 1;
        }
        if (visibleCapacity <= 5) {
            return 2;
        }
        return Math.max(2, visibleCapacity / 2);
    }

    private float getWindowStartFloat(float focusIndex) {
        float pinned = getPinnedRowIndex();
        return clampWindowStart(focusIndex - pinned);
    }

    private float clampWindowStart(float windowStart) {
        int minStart = -getPinnedRowIndex();
        int maxStart = Math.max(0, mStates.size() - getVisibleLineCapacity());
        if (windowStart < minStart) {
            return minStart;
        }
        if (windowStart > maxStart) {
            return maxStart;
        }
        return windowStart;
    }

    private float easeInOutCubic(float t) {
        if (t < 0.5f) {
            return 4 * t * t * t;
        } else {
            float f = -2 * t + 2;
            return 1 - (f * f * f) / 2;
        }
    }

    private float easeInOutSine(float t) {
        return (float) (-(Math.cos(Math.PI * t) - 1f) / 2f);
    }

    private float springEaseOut(float t) {
        float eased = easeInOutSine(t);
        float wave = (float) Math.sin(Math.PI * t);
        return clamp01(eased + (wave * (1f - t) * 0.06f));
    }

    private float lerp(float start, float end, float fraction) {
        return start + ((end - start) * fraction);
    }

    private float clamp01(float value) {
        if (value < 0f) return 0f;
        if (value > 1f) return 1f;
        return value;
    }

    private void ensureVelocityTracker() {
        if (mVelocityTracker == null) {
            mVelocityTracker = VelocityTracker.obtain();
        }
    }

    private void releaseVelocityTracker() {
        if (mVelocityTracker != null) {
            mVelocityTracker.recycle();
            mVelocityTracker = null;
        }
    }

    private float alphaForDistance(int distance) {
        if (distance == 0) return 1f;
        if (distance == 1) return 0.72f;
        if (distance == 2) return 0.45f;
        if (distance == 3) return 0.25f;
        return 0.12f;
    }

    private float alphaForDistance(float distance) {
        if (distance <= 0f) return 1f;
        if (distance <= 1f) return lerp(1f, 0.72f, distance);
        if (distance <= 2f) return lerp(0.72f, 0.45f, distance - 1f);
        if (distance <= 3f) return lerp(0.45f, 0.25f, distance - 2f);
        if (distance <= 4f) return lerp(0.25f, 0.12f, distance - 3f);
        return 0.12f;
    }

    private float scaleForDistance(float distance) {
        if (distance <= 0f) return 1.2f;
        if (distance <= 1f) return lerp(1.2f, 1.08f, distance);
        if (distance <= 2f) return lerp(1.08f, 1f, distance - 1f);
        return 1f;
    }

    private void cancelAllAnimators() {
        for (int i = 0; i < mAnimators.size(); i++) {
            ValueAnimator animator = mAnimators.get(i);
            if (animator != null) {
                animator.cancel();
            }
        }
        mAnimators.clear();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelAllAnimators();
        removeCallbacks(mFrameTicker);
        if (mHandler != null) {
            mHandler.removeCallbacksAndMessages(null);
        }
        releaseVelocityTracker();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        if (height == 0) {
            height = (int) dp(360f);
        }
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!mHasLyrics || mStates.isEmpty()) {
            Paint.FontMetrics hintMetrics = mHintPaint.getFontMetrics();
            float hintY = getHeight() / 2f - (hintMetrics.ascent + hintMetrics.descent) / 2f;
            drawMultilineText(canvas, mHintText, getWidth() / 2f, hintY, mHintPaint, getWidth() - dp(32f), true);
            return;
        }

        for (int i = mStates.size() - 1; i >= 0; i--) {
            LineState state = mStates.get(i);
            if (state.currentAlpha <= 0.01f || !isStateVisibleForDraw(state)) {
                continue;
            }

            float scale = state.currentScale;
            boolean timedActive = isTimedLineActive(state.line);
            int color = (i == mCurrentIndex || timedActive) ? mActiveColor : ((Math.abs(i - mCurrentIndex) == 1) ? NORMAL_COLOR : FADE_COLOR);
            mTextPaint.setColor(color);
            mTextPaint.setAlpha((int) (255 * state.currentAlpha));

            float lineDriftY = 0f;
            float lineDriftX = 0f;
            if (mPlaybackRunning && !mIsIntroAnimating && !mIsUserDragging) {
                int distance = Math.abs(i - mCurrentIndex);
                if (distance == 0) {
                    long now = SystemClock.elapsedRealtime();
                    lineDriftY = (float) (Math.sin(now / 1100.0) * dp(1.2f) + Math.cos(now / 1700.0) * dp(0.5f));
                    lineDriftX = (float) (Math.sin(now / 1500.0 + 0.5) * dp(0.65f));
                } else if (distance == 1) {
                    long now = SystemClock.elapsedRealtime();
                    lineDriftY = (float) (-Math.sin(now / 1100.0) * dp(0.45f));
                }
            }

            canvas.save();
            canvas.translate(state.currentX + lineDriftX, state.currentY + lineDriftY);
            canvas.scale(scale, scale);
            float drawWidth = resolveDrawWidth(state, scale);

            if (state.line != null && state.line.hasTimedWords()) {
                drawTimedLineText(canvas, state, 0f, 0f, mTextPaint,
                        drawWidth);
            } else if (mEnableMultilineLayout) {
                drawMultilineText(canvas, state.text, 0f, 0f, mTextPaint,
                        drawWidth, true);
            } else {
                drawSingleLineText(canvas, state.text, 0f, 0f, mTextPaint,
                        drawWidth);
            }

            canvas.restore();
        }
    }

    private boolean isStateVisibleForDraw(LineState state) {
        if (state == null) {
            return false;
        }
        float estimatedHalfHeight = Math.max(getLineSlotHeight(state.index) * 0.5f, (getLineSlotHeight(state.index) * state.currentScale) * 0.55f);
        float top = state.currentY - estimatedHalfHeight;
        float bottom = state.currentY + estimatedHalfHeight;
        return bottom >= -mLineHeight && top <= getHeight() + mLineHeight;
    }

    private float resolveDrawWidth(LineState state, float scale) {
        if (state != null && state.lockedWrapWidth > 0f) {
            return state.lockedWrapWidth;
        }
        float width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(80f), (width - (mSidePadding * 2f)) / (scale > 0f ? scale : 1f));
    }

    private boolean isTimedLineActive(LyricLine line) {
        if (line == null || !line.hasTimedWords()) {
            return false;
        }
        return mCurrentTimeMs >= line.getTime() && mCurrentTimeMs <= Math.max(line.getEndTime(), line.getTime());
    }

    private void refreshCurrentHighlightTarget() {
        if (mCurrentIndex < 0 || mCurrentIndex >= mStates.size()) {
            return;
        }
        LineState currentState = mStates.get(mCurrentIndex);
        if (currentState == null || currentState.line == null || !currentState.line.hasTimedWords()) {
            return;
        }
        boolean timedActive = isTimedLineActive(currentState.line);
        float target = resolveHighlightAlpha(currentState.line, timedActive, 0);
        if (Math.abs(currentState.targetHighlightAlpha - target) > 0.001f) {
            currentState.targetHighlightAlpha = target;
            if (currentState.highlightLinear != null) {
                currentState.highlightLinear.setTargetPosition(target, 0f);
            }
        }
    }

    private void drawSingleLineText(Canvas canvas, String text, float x, float centerY, TextPaint paint, float width) {
        if (text == null) {
            return;
        }
        CharSequence displayText = TextUtils.ellipsize(text.replace('\n', ' '), paint, Math.max(1f, width), TextUtils.TruncateAt.END);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
        float textWidth = paint.measureText(displayText.toString());
        float drawX = x + Math.max(0f, (width - textWidth) / 2f);
        canvas.drawText(displayText.toString(), drawX, baseline, paint);
    }

    private void drawMultilineText(Canvas canvas, String text, float x, float centerY, TextPaint paint, float width, boolean centered) {
        if (text == null) {
            return;
        }
        int availableWidth = Math.max(1, (int) width);
        StaticLayout layout = new StaticLayout(
                text,
                paint,
                availableWidth,
                Layout.Alignment.ALIGN_CENTER,
                1.08f,
                dp(2f),
                true);
        canvas.save();
        float translateY = centerY - (layout.getHeight() / 2f);
        canvas.translate(x, translateY);
        layout.draw(canvas);
        canvas.restore();
    }

    private void drawTimedLineText(Canvas canvas, LineState state, float x, float centerY, TextPaint paint, float width) {
        LyricLine line = state != null ? state.line : null;
        if (line == null || line.getText() == null) {
            return;
        }
        String text = line.getText();
        int lineBreak = text.indexOf('\n');
        String primaryText = lineBreak >= 0 ? text.substring(0, lineBreak) : text;
        String translationText = lineBreak >= 0 ? text.substring(lineBreak + 1).trim() : "";

        Paint.FontMetrics metrics = paint.getFontMetrics();
        float primaryHeight = metrics.descent - metrics.ascent;
        float primaryLineGap = dp(4f);
        int primaryLineCount = countWrappedTimedLines(primaryText, width);
        float translationGap = dp(6f);
        float totalHeight = (primaryHeight * primaryLineCount) + (Math.max(0, primaryLineCount - 1) * primaryLineGap);
        if (translationText.length() > 0) {
            totalHeight += primaryHeight + translationGap;
        }
        float primaryTop = centerY - (totalHeight / 2f);
        float primaryBaseline = primaryTop - metrics.ascent;
        drawTimedPrimaryLine(canvas, state, x, primaryBaseline, paint, width, primaryHeight + primaryLineGap);

        if (translationText.length() > 0) {
            int previousAlpha = paint.getAlpha();
            paint.setColor(NORMAL_COLOR);
            paint.setAlpha((int) (previousAlpha * 0.88f));
            float translationBaseline = primaryBaseline
                    + ((primaryLineCount - 1) * (primaryHeight + primaryLineGap))
                    + primaryHeight + translationGap;
            float transWidth = paint.measureText(translationText);
            float transX = x + Math.max(0f, (width - transWidth) / 2f);
            canvas.drawText(translationText, transX, translationBaseline, paint);
            paint.setAlpha(previousAlpha);
        }
    }

    private void drawProgressLineText(Canvas canvas, LineState state, float x, float centerY,
                                      TextPaint paint, float width, boolean multiline) {
        if (state == null || state.line == null || state.text == null) {
            return;
        }
        float progress = resolveLinePlaybackProgress(state.line, state.index);
        int alpha = paint.getAlpha();
        mHighlightPaint.setAlpha(alpha);
        mHighlightPaint.setStrokeWidth(dp(0.55f) + (dp(0.30f) * easeOutQuart(progress)));
        if (multiline) {
            drawProgressMultilineText(canvas, state.text, x, centerY, paint, width, progress);
        } else {
            drawProgressSingleLineText(canvas, state.text, x, centerY, paint, width, progress);
        }
        mHighlightPaint.setStrokeWidth(dp(0.55f));
    }

    private void drawProgressSingleLineText(Canvas canvas, String text, float x, float centerY,
                                            TextPaint paint, float width, float progress) {
        CharSequence displayText = TextUtils.ellipsize(text.replace('\n', ' '), paint,
                Math.max(1f, width), TextUtils.TruncateAt.END);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
        String rendered = displayText.toString();
        float renderedWidth = paint.measureText(rendered);
        float drawX = x + Math.max(0f, (width - renderedWidth) / 2f);
        canvas.drawText(rendered, drawX, baseline, paint);
        if (progress > 0f && renderedWidth > 0f) {
            canvas.save();
            canvas.clipRect(drawX, baseline + metrics.ascent - dp(4f),
                    drawX + (renderedWidth * progress), baseline + metrics.descent + dp(4f));
            canvas.drawText(rendered, drawX, baseline, mHighlightPaint);
            canvas.restore();
        }
    }

    private void drawProgressMultilineText(Canvas canvas, String text, float x, float centerY,
                                           TextPaint paint, float width, float progress) {
        int availableWidth = Math.max(1, (int) width);
        StaticLayout layout = new StaticLayout(
                text,
                paint,
                availableWidth,
                Layout.Alignment.ALIGN_CENTER,
                1.08f,
                dp(2f),
                true);
        float translateY = centerY - (layout.getHeight() / 2f);
        canvas.save();
        canvas.translate(x, translateY);
        layout.draw(canvas);
        if (progress > 0f) {
            StaticLayout highlightLayout = new StaticLayout(
                    text,
                    mHighlightPaint,
                    availableWidth,
                    Layout.Alignment.ALIGN_CENTER,
                    1.08f,
                    dp(2f),
                    true);
            canvas.save();
            canvas.clipRect(0f, 0f, availableWidth * progress, layout.getHeight());
            highlightLayout.draw(canvas);
            canvas.restore();
        }
        canvas.restore();
    }

    private void drawTimedPrimaryLine(Canvas canvas, LineState state,
                                      float startX, float baseline, TextPaint paint,
                                      float availableWidth, float lineAdvance) {
        LyricLine line = state != null ? state.line : null;
        List<LyricLine.TimedWord> timedWords = line != null ? line.getTimedWords() : null;
        if (timedWords == null || timedWords.isEmpty()) {
            String txt = line != null && line.getText() != null ? line.getText() : "";
            float tw = paint.measureText(txt);
            canvas.drawText(txt, startX + Math.max(0f, (availableWidth - tw) / 2f), baseline, paint);
            return;
        }
        int alpha = paint.getAlpha();
        Paint.FontMetrics metrics = paint.getFontMetrics();

        mTextPaint.setAlpha(alpha);
        float trailingHighlight = state != null ? clamp01(state.currentHighlightAlpha) : 0f;
        mHighlightPaint.setAlpha((int) (alpha * Math.max(trailingHighlight, 0f)));
        float baseStrokeWidth = dp(0.55f);
        float settleProgress = resolvePostSweepSettleProgress(line);

        List<List<LyricLine.TimedWord>> lines = new ArrayList<List<LyricLine.TimedWord>>();
        List<Float> lineWidths = new ArrayList<Float>();
        List<LyricLine.TimedWord> currentLine = new ArrayList<LyricLine.TimedWord>();
        float currentLineWidth = 0f;

        for (int i = 0; i < timedWords.size(); i++) {
            LyricLine.TimedWord word = timedWords.get(i);
            String wordText = word.getText();
            if (wordText == null || wordText.length() == 0) continue;
            float wordWidth = paint.measureText(wordText);
            if (!currentLine.isEmpty() && (currentLineWidth + wordWidth > availableWidth)) {
                lines.add(currentLine);
                lineWidths.add(currentLineWidth);
                currentLine = new ArrayList<LyricLine.TimedWord>();
                currentLineWidth = 0f;
            }
            currentLine.add(word);
            currentLineWidth += wordWidth;
        }
        if (!currentLine.isEmpty()) {
            lines.add(currentLine);
            lineWidths.add(currentLineWidth);
        }

        float currentBaseline = baseline;
        int wordIndexGlobal = 0;

        for (int lineIdx = 0; lineIdx < lines.size(); lineIdx++) {
            List<LyricLine.TimedWord> lineWords = lines.get(lineIdx);
            float totalWidth = lineWidths.get(lineIdx);
            float cursorX = startX + Math.max(0f, (availableWidth - totalWidth) / 2f);

            for (int i = 0; i < lineWords.size(); i++) {
                LyricLine.TimedWord word = lineWords.get(i);
                String wordText = word.getText();
                float wordWidth = paint.measureText(wordText);

                float wordEmphasis = resolveWordEmphasisProgress(state, line, word, wordIndexGlobal, timedWords.size());
                float settledEmphasis = wordEmphasis * (1f - settleProgress);
                float wordOffsetY = resolveWordFloatOffsetY(settledEmphasis)
                        + resolveWordDriftOffsetY(state, line, word, wordIndexGlobal, timedWords.size(), settledEmphasis);
                float wordOffsetX = resolveWordFloatOffsetX(settledEmphasis, wordIndexGlobal, timedWords.size())
                        + resolveWordDriftOffsetX(state, line, word, wordIndexGlobal, timedWords.size(), settledEmphasis);
                float drawX = cursorX + wordOffsetX;
                float drawBaseline = currentBaseline + wordOffsetY;

                canvas.drawText(wordText, drawX, drawBaseline, mTextPaint);

                mHighlightPaint.setStrokeWidth(baseStrokeWidth + (dp(0.42f) * settledEmphasis));

                if (mCurrentTimeMs >= word.getEndTime()) {
                    canvas.drawText(wordText, drawX, drawBaseline, mHighlightPaint);
                } else if (mCurrentTimeMs >= word.getStartTime()) {
                    long duration = Math.max(1L, word.getEndTime() - word.getStartTime());
                    float progress = clamp01((mCurrentTimeMs - word.getStartTime()) / (float) duration);
                    float fillWidth = wordWidth * progress;
                    if (fillWidth > 0f) {
                        canvas.save();
                        canvas.clipRect(drawX, drawBaseline + metrics.ascent - dp(4f),
                                drawX + fillWidth, drawBaseline + metrics.descent + dp(4f));
                        canvas.drawText(wordText, drawX, drawBaseline, mHighlightPaint);
                        canvas.restore();
                    }
                }

                mHighlightPaint.setStrokeWidth(baseStrokeWidth);
                cursorX += wordWidth;
                wordIndexGlobal++;
            }

            currentBaseline += lineAdvance;
        }
    }

    private float resolveWordEmphasisProgress(LineState state, LyricLine line,
                                              LyricLine.TimedWord word, int wordIndex, int totalWords) {
        if (line == null || word == null) {
            return 0f;
        }
        long duration = Math.max(120L, word.getEndTime() - word.getStartTime());
        long leadIn = Math.min(180L, (long) (duration * 0.28f));
        long windowStart = word.getStartTime() - leadIn;
        long lineFadeEnd = Math.max(line.getEndTime(), word.getEndTime()) + 650L;
        if (mCurrentTimeMs <= windowStart || mCurrentTimeMs >= lineFadeEnd) {
            return 0f;
        }
        float envelope;
        if (mCurrentTimeMs < word.getEndTime()) {
            float progress = clamp01((mCurrentTimeMs - windowStart) / (float) Math.max(1L, word.getEndTime() - windowStart));
            envelope = (float) Math.sin(progress * Math.PI * 0.5);
        } else {
            envelope = resolveWordSustainProgress(state, line, word);
        }
        return clamp01(envelope);
    }

    private float resolveWordFloatOffsetY(float emphasis) {
        return -dp(2.4f) * emphasis;
    }

    private float resolveWordFloatOffsetX(float emphasis, int wordIndex, int totalWords) {
        float direction = ((wordIndex % 2) == 0) ? -1f : 1f;
        float balance = totalWords <= 1 ? 0f : ((wordIndex / (float) (totalWords - 1)) - 0.5f);
        return dp(0.85f) * emphasis * (direction * 0.25f + balance * 0.35f);
    }

    private float resolveWordDriftOffsetY(LineState state, LyricLine line,
                                          LyricLine.TimedWord word, int wordIndex,
                                          int totalWords, float emphasis) {
        if (line == null || word == null) {
            return 0f;
        }
        long elapsed = mCurrentTimeMs - line.getTime();
        float wavePhase = (elapsed / 900f) + (wordIndex * 0.42f);
        float continuousBreath = (float) Math.sin(wavePhase) * dp(0.9f);

        if (mCurrentTimeMs < word.getEndTime()) {
            return continuousBreath * (0.4f + 0.6f * emphasis);
        }

        float sustain = resolveWordSustainProgress(state, line, word);
        float release = resolveWordFloatReleaseProgress(line, word);
        float energy = Math.max(sustain, release);
        float easedEnergy = easeOutQuart(energy);
        float settlePhase = ((mCurrentTimeMs - word.getEndTime()) / 480f) + (wordIndex * 0.3f);
        float ripple = (float) Math.sin(settlePhase) * dp(1.2f);

        return (continuousBreath * 0.4f) - (ripple * easedEnergy);
    }

    private float resolveWordDriftOffsetX(LineState state, LyricLine line,
                                          LyricLine.TimedWord word, int wordIndex,
                                          int totalWords, float emphasis) {
        if (line == null || word == null) {
            return 0f;
        }
        long elapsed = mCurrentTimeMs - line.getTime();
        float wavePhase = (elapsed / 1200f) + (wordIndex * 0.35f);
        float continuousSway = (float) Math.cos(wavePhase) * dp(0.6f);

        if (mCurrentTimeMs < word.getEndTime()) {
            return continuousSway * (0.4f + 0.6f * emphasis);
        }

        float sustain = resolveWordSustainProgress(state, line, word);
        float release = resolveWordFloatReleaseProgress(line, word);
        float energy = Math.max(sustain, release);
        float balance = totalWords <= 1 ? 0f : ((wordIndex / (float) (totalWords - 1)) - 0.5f);
        float phase = ((mCurrentTimeMs - word.getEndTime()) / 650f) + (wordIndex * 0.25f);
        float sway = (float) Math.cos(phase) * dp(0.8f);

        return continuousSway * 0.3f + sway * easeOutQuart(energy) * (0.6f + Math.abs(balance) * 0.4f);
    }

    private float resolveWordSustainProgress(LineState state, LyricLine line, LyricLine.TimedWord word) {
        if (line == null || word == null) {
            return 0f;
        }
        if (isTimedLineActive(line)) {
            return 1f;
        }
        float trailing = state != null ? clamp01(state.currentHighlightAlpha) : 0f;
        float release = resolveWordFloatReleaseProgress(line, word);
        return Math.max(trailing, release);
    }

    private float resolveWordFloatReleaseProgress(LyricLine line, LyricLine.TimedWord word) {
        if (line == null || word == null) {
            return 0f;
        }
        if (mCurrentTimeMs <= word.getEndTime()) {
            return 0f;
        }
        long releaseStart = word.getEndTime();
        long releaseEnd = releaseStart + WORD_FLOAT_RELEASE_MS;
        long lineClampEnd = Math.max(releaseStart, line.getEndTime() + LINE_FLOAT_RELEASE_MS);
        if (releaseEnd > lineClampEnd) {
            releaseEnd = lineClampEnd;
        }
        if (releaseEnd <= releaseStart) {
            return 0f;
        }
        float release = 1f - clamp01((mCurrentTimeMs - releaseStart) / (float) (releaseEnd - releaseStart));
        return easeOutQuart(release);
    }

    private float resolvePostSweepSettleProgress(LyricLine line) {
        if (line == null || !line.hasTimedWords()) {
            return 0f;
        }
        if (isTimedLineActive(line) || mCurrentTimeMs <= line.getEndTime()) {
            return 0f;
        }
        float progress = clamp01((mCurrentTimeMs - line.getEndTime()) / (float) POST_SWEEP_SETTLE_MS);
        return easeInOutSine(progress);
    }

    private float resolveLinePlaybackProgress(LyricLine line, int lineIndex) {
        if (line == null) {
            return 0f;
        }
        long startTime = line.getTime();
        long endTime = line.getEndTime();
        if (lineIndex >= 0 && lineIndex + 1 < mLyrics.size()) {
            endTime = Math.max(endTime, mLyrics.get(lineIndex + 1).getTime());
        }
        if (endTime <= startTime) {
            endTime = startTime + 1200L;
        }
        return clamp01((mCurrentTimeMs - startTime) / (float) (endTime - startTime));
    }

    private float easeOutQuart(float t) {
        float inv = 1f - clamp01(t);
        return 1f - (inv * inv * inv * inv);
    }

    private float dp(float value) {
        return value * mDensity;
    }

    private float sp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                value,
                getResources().getDisplayMetrics()
        );
    }

    private static class LineState {
        LyricLine line;
        String text;
        int index;
        float currentX;
        float targetX;
        float currentY;
        float targetY;
        float currentAlpha;
        float targetAlpha;
        float currentScale;
        float targetScale;
        float currentHighlightAlpha;
        float targetHighlightAlpha;
        float layoutHeight;
        float cachedMeasureWidth;
        float lockedWrapWidth;
        SpringValue posYSpring;
        SpringValue scaleSpring;
        LinearValue alphaLinear;
        LinearValue highlightLinear;
    }

    private static class LinearValue {
        private float mCurrent;
        private float mTarget;
        private float mStart;
        private float mDurationSeconds;
        private float mElapsedSeconds;
        private float mQueuedDelaySeconds;
        private Float mQueuedTarget;

        LinearValue(float value, float durationSeconds) {
            mCurrent = value;
            mTarget = value;
            mStart = value;
            mDurationSeconds = durationSeconds;
            mElapsedSeconds = durationSeconds;
        }

        void setPosition(float value) {
            mCurrent = value;
            mTarget = value;
            mStart = value;
            mElapsedSeconds = mDurationSeconds;
            mQueuedTarget = null;
            mQueuedDelaySeconds = 0f;
        }

        void setTargetPosition(float value, float delaySeconds) {
            if (delaySeconds > 0f) {
                mQueuedTarget = Float.valueOf(value);
                mQueuedDelaySeconds = delaySeconds;
                return;
            }
            mQueuedTarget = null;
            mQueuedDelaySeconds = 0f;
            mStart = mCurrent;
            mTarget = value;
            mElapsedSeconds = 0f;
        }

        void update(float deltaSeconds) {
            if (mQueuedTarget != null) {
                mQueuedDelaySeconds -= deltaSeconds;
                if (mQueuedDelaySeconds <= 0f) {
                    setTargetPosition(mQueuedTarget.floatValue(), 0f);
                }
            }
            if (arrived()) {
                mCurrent = mTarget;
                return;
            }
            mElapsedSeconds += deltaSeconds;
            float progress = mDurationSeconds <= 0f ? 1f : Math.min(1f, mElapsedSeconds / mDurationSeconds);
            float eased = (float) (-(Math.cos(Math.PI * progress) - 1f) / 2f);
            mCurrent = mStart + ((mTarget - mStart) * eased);
        }

        boolean arrived() {
            return mQueuedTarget == null && Math.abs(mCurrent - mTarget) < 0.001f && mElapsedSeconds >= mDurationSeconds;
        }

        float getCurrentPosition() {
            return mCurrent;
        }
    }

    private static class SpringValue {
        private float mCurrent;
        private float mTarget;
        private float mVelocity;
        private float mQueuedDelaySeconds;
        private Float mQueuedTarget;
        private float mMass;
        private float mDamping;
        private float mStiffness;

        SpringValue(float value, float mass, float damping, float stiffness) {
            mCurrent = value;
            mTarget = value;
            mMass = mass;
            mDamping = damping;
            mStiffness = stiffness;
        }

        void setPosition(float value) {
            mCurrent = value;
            mTarget = value;
            mVelocity = 0f;
            mQueuedTarget = null;
            mQueuedDelaySeconds = 0f;
        }

        void setTargetPosition(float value, float delaySeconds) {
            if (delaySeconds > 0f) {
                mQueuedTarget = Float.valueOf(value);
                mQueuedDelaySeconds = delaySeconds;
                return;
            }
            mQueuedTarget = null;
            mQueuedDelaySeconds = 0f;
            mTarget = value;
        }

        void setParams(float mass, float damping, float stiffness) {
            mMass = mass;
            mDamping = damping;
            mStiffness = stiffness;
        }

        void update(float deltaSeconds) {
            if (mQueuedTarget != null) {
                mQueuedDelaySeconds -= deltaSeconds;
                if (mQueuedDelaySeconds <= 0f) {
                    setTargetPosition(mQueuedTarget.floatValue(), 0f);
                }
            }
            float displacement = mCurrent - mTarget;
            float acceleration = ((-mStiffness * displacement) - (mDamping * mVelocity)) / mMass;
            mVelocity += acceleration * deltaSeconds;
            mCurrent += mVelocity * deltaSeconds;
            if (arrived()) {
                mCurrent = mTarget;
                mVelocity = 0f;
            }
        }

        boolean arrived() {
            return mQueuedTarget == null && Math.abs(mCurrent - mTarget) < 0.01f && Math.abs(mVelocity) < 0.01f;
        }

        float getCurrentPosition() {
            return mCurrent;
        }
    }
}
