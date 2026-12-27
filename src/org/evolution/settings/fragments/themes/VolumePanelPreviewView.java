/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.settings.fragments.themes;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;

import com.android.settings.R;

/**
 * The SystemUI volume panel in one of its styles, the values of the volume_panel_style secure
 * setting. Sizes are SystemUI dp, drawn on a 200 by 240 dp area and scaled to the view. Mini mode
 * drops the margins for thumbnails. The drawing follows StyledVolumePanelLook and the volume_panel_*
 * resources in SystemUI, and its axion/volume package for the last two, keep them in step.
 */
public class VolumePanelPreviewView extends View {
    public static final int STOCK = 0;
    public static final int EXPANDABLE = 1;
    public static final int ONE_UI = 2;
    public static final int MYUI = 3;
    public static final int COLOR_OS = 4;
    public static final int NOTHING_OS = 5;
    public static final int MOTOROLA = 6;
    public static final int PLASMA = 7;

    private static final float AREA_WIDTH = 200f;
    private static final float AREA_HEIGHT = 240f;
    // How full each pill is, shared by every style so the looks are easy to compare.
    private static final float[] LEVELS = {.7f, .45f, .85f, .3f};

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final RectF mRect = new RectF();
    private final int mPrimary;
    private final int mOnPrimary;
    private final int mAccent500;
    private final float mDensity;
    private final float mCardRadius;
    private int mStyle = STOCK;
    private boolean mMini;
    private float mScale;

    public VolumePanelPreviewView(Context context) {
        this(context, null);
    }

    public VolumePanelPreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        mDensity = getResources().getDisplayMetrics().density;
        mCardRadius = getResources().getDimension(R.dimen.preview_card_corner_radius);
        mPrimary = context.getColor(android.R.color.system_accent1_200);
        mOnPrimary = context.getColor(android.R.color.system_accent1_800);
        mAccent500 = context.getColor(android.R.color.system_accent1_500);
        // The thumbnails round themselves; the full preview is clipped by its PreviewStage.
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mCardRadius);
            }
        });
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setStyle(int style) {
        if (mStyle != style) {
            mStyle = style;
            invalidate();
        }
    }

    public void setMini(boolean mini) {
        mMini = mini;
        setClipToOutline(mini);
        invalidateOutline();
        invalidate();
    }

    private float d(float value) {
        return value * mScale;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        drawBackdrop(canvas, w, h);

        final float pad = (mMini ? 8 : 16) * mDensity;
        mScale = Math.min((w - pad * 2) / AREA_WIDTH, (h - pad * 2) / AREA_HEIGHT);
        if (mStyle == PLASMA) {
            drawPlasma(canvas, w, h);
        } else {
            canvas.save();
            canvas.translate((w - AREA_WIDTH * mScale) / 2f, (h - AREA_HEIGHT * mScale) / 2f);
            switch (mStyle) {
                case EXPANDABLE:
                    drawExpandable(canvas);
                    break;
                case ONE_UI:
                    drawOneUi(canvas);
                    break;
                case MYUI:
                    drawMyUi(canvas);
                    break;
                case COLOR_OS:
                    drawColorOs(canvas);
                    break;
                case NOTHING_OS:
                    drawNothingOs(canvas);
                    break;
                case MOTOROLA:
                    drawMotorola(canvas);
                    break;
                default:
                    drawStock(canvas);
                    break;
            }
            canvas.restore();
        }

        if (isSelected()) {
            mPaint.setShader(null);
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(2.5f * mDensity);
            mPaint.setColor(mPrimary);
            mRect.set(0, 0, w, h);
            mRect.inset(1.25f * mDensity, 1.25f * mDensity);
            final float r = mCardRadius - mDensity;
            canvas.drawRoundRect(mRect, r, r, mPaint);
            mPaint.setStyle(Paint.Style.FILL);
        }
    }

    /** A wallpaper, which every style but the stock panel is drawn straight on or over. */
    private void drawBackdrop(Canvas canvas, int w, int h) {
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(new LinearGradient(0, 0, w * .4f, h, 0xFF3B2440, 0xFF101527,
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, mPaint);
        mPaint.setShader(new RadialGradient(w * .25f, h * .15f, Math.max(w, h) * .8f,
                alpha(mAccent500, .75f), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, mPaint);
        mPaint.setShader(new RadialGradient(w * .85f, h * .9f, Math.max(w, h) * .7f,
                0xCC2E5BD8, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, mPaint);
        mPaint.setShader(null);
    }

    // The stock panel: a dark card with one tall slider and the ringer and settings buttons.
    private void drawStock(Canvas canvas) {
        final float x = 76;
        final float width = 48;
        round(canvas, x, 8, width, 224, 24, 0xFF24272C);
        round(canvas, x + 4, 14, 40, 150, 12, 0xFF3A3F46);
        final float fill = 150 * LEVELS[0];
        round(canvas, x + 4, 14 + 150 - fill, 40, fill, 12, mPrimary);
        icon(canvas, x + 24, 14 + 150 - 16, 4, mOnPrimary);
        round(canvas, x + 4, 172, 40, 24, 12, 0xFF3A3F46);
        circle(canvas, x + 24, 184, 5, 0xFFEDEEF0);
        circle(canvas, x + 24, 214, 8, 0xFF3A3F46);
        circle(canvas, x + 24, 214, 3.5f, 0xFFEDEEF0);
    }

    // Expandable: pills drawn on the wallpaper with no card, a pill per stream once opened.
    private void drawExpandable(Canvas canvas) {
        final float pillWidth = 40;
        final float gap = 10;
        final float height = 150;
        final float x0 = (AREA_WIDTH - (pillWidth * 3 + gap * 2)) / 2;
        for (int i = 0; i < 3; i++) {
            final float x = x0 + i * (pillWidth + gap);
            pill(canvas, x, 20, pillWidth, height, 0x99787880, 0xFFFFFFFF, LEVELS[i], 0x26000000);
            icon(canvas, x + pillWidth / 2, 20 + height - 18, 4,
                    LEVELS[i] * height > 30 ? 0xFF1B1B1F : 0xFFFFFFFF);
        }
        final float y = 20 + height + 16;
        final float[] xs = {x0 + pillWidth / 2, x0 + pillWidth * 1.5f + gap,
                x0 + pillWidth * 2.5f + gap * 2};
        for (float cx : xs) {
            circle(canvas, cx, y + 16, 16, 0x59000000);
            circle(canvas, cx, y + 16, 4, 0xFFFFFFFF);
        }
    }

    // One UI: a frosted card with a header, white pills with a label under each and a collapse
    // button.
    private void drawOneUi(Canvas canvas) {
        final float cardWidth = 176;
        final float x = (AREA_WIDTH - cardWidth) / 2;
        round(canvas, x, 10, cardWidth, 220, 28, 0x66FFFFFF);
        round(canvas, x + 20, 26, 44, 8, 4, 0xFF3C3C3C);
        circle(canvas, x + cardWidth - 28, 30, 7, 0x33000000);
        final float pillWidth = 34;
        final float gap = 12;
        final float x0 = x + (cardWidth - (pillWidth * 4 + gap * 3)) / 2;
        for (int i = 0; i < 4; i++) {
            final float px = x0 + i * (pillWidth + gap);
            pill(canvas, px, 50, pillWidth, 140, 0x59FFFFFF, 0xFFF7F7F7, LEVELS[i], 0);
            icon(canvas, px + pillWidth / 2, 50 + 140 - 16, 4, 0xFF1B1B1B);
            round(canvas, px + 5, 198, pillWidth - 10, 6, 3, 0xFF3C3C3C);
        }
    }

    // MyUI: a dark card with a title, thin tracks with a round thumb and a Done button.
    private void drawMyUi(Canvas canvas) {
        final float cardWidth = 176;
        final float x = (AREA_WIDTH - cardWidth) / 2;
        round(canvas, x, 10, cardWidth, 220, 30, 0xE61E2126);
        round(canvas, x + 18, 26, 70, 8, 4, 0xFFFFFFFF);
        final float trackWidth = 5;
        final float gap = 34;
        final float x0 = x + (cardWidth - (trackWidth + gap * 3)) / 2;
        for (int i = 0; i < 4; i++) {
            final float cx = x0 + i * gap + trackWidth / 2;
            final float top = 52;
            final float height = 118;
            round(canvas, cx - trackWidth / 2, top, trackWidth, height, 2.5f, 0xFF060708);
            final float fill = height * LEVELS[i];
            round(canvas, cx - trackWidth / 2, top + height - fill, trackWidth, fill, 2.5f,
                    0xFFA8C7FA);
            circle(canvas, cx, top + height - fill, 8, 0xFFA8C7FA);
            circle(canvas, cx, top + height + 14, 5, 0xFFFFFFFF);
        }
        round(canvas, x + 18, 196, cardWidth - 36, 24, 12, 0x33FFFFFF);
        round(canvas, x + cardWidth / 2 - 16, 205, 32, 6, 3, 0xFFFFFFFF);
    }

    // ColorOS: tall glass pills with a bright fill and the icon at the bottom, and a round button
    // under them that opens the other streams.
    private void drawColorOs(Canvas canvas) {
        final float pillWidth = 40;
        final float gap = 12;
        final float height = 160;
        final float x0 = (AREA_WIDTH - (pillWidth * 3 + gap * 2)) / 2;
        for (int i = 0; i < 3; i++) {
            final float x = x0 + i * (pillWidth + gap);
            pill(canvas, x, 14, pillWidth, height, 0x40FFFFFF, 0xF7FFFFFF, LEVELS[i], 0x40FFFFFF);
            icon(canvas, x + pillWidth / 2, 14 + height - 20, 4.5f,
                    LEVELS[i] * height > 38 ? 0xB3000000 : 0xE6FFFFFF);
        }
        final float cx = AREA_WIDTH / 2;
        round(canvas, cx - pillWidth / 2, 14 + height + 14, pillWidth, 34, 17, 0x40FFFFFF);
        circle(canvas, cx - 6, 14 + height + 31, 2, 0xE6FFFFFF);
        circle(canvas, cx, 14 + height + 31, 2, 0xE6FFFFFF);
        circle(canvas, cx + 6, 14 + height + 31, 2, 0xE6FFFFFF);
    }

    // NothingOS: a round ringer button over a frosted card with one slim pill and an arrow that
    // opens the other streams.
    private void drawNothingOs(Canvas canvas) {
        final float x = 76;
        final float width = 48;
        final float cx = x + width / 2;
        circle(canvas, cx, 30, 24, 0xCC24272C);
        circle(canvas, cx, 30, 6, 0xFFEDEEF0);
        round(canvas, x, 60, width, 172, 24, 0xCC24272C);
        pill(canvas, cx - 7, 76, 14, 102, 0x33FFFFFF, mPrimary, LEVELS[0], 0);
        icon(canvas, cx, 191, 4, 0xFFEDEEF0);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(d(2));
        mPaint.setColor(0xFFEDEEF0);
        canvas.drawLine(d(cx + 2), d(207), d(cx - 3), d(212), mPaint);
        canvas.drawLine(d(cx - 3), d(212), d(cx + 2), d(217), mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }

    // Motorola: one rounded card with the ringer on top, a thin track with a round thumb and the
    // more button under a divider, and the captions button below it.
    private void drawMotorola(Canvas canvas) {
        final float x = 76;
        final float width = 48;
        final float cx = x + width / 2;
        round(canvas, x, 8, width, 176, 24, 0xCC24272C);
        circle(canvas, cx, 28, 5, 0xFFEDEEF0);
        final float top = 46;
        final float height = 80;
        final float fill = height * LEVELS[0];
        round(canvas, cx - 2.5f, top, 5, height, 2.5f, 0xCC000000);
        round(canvas, cx - 2.5f, top + height - fill, 5, fill, 2.5f, mPrimary);
        circle(canvas, cx, top + height - fill, 8, mPrimary);
        icon(canvas, cx, 141, 4, 0xFFEDEEF0);
        round(canvas, cx - 10, 154, 20, 1, .5f, 0x29FFFFFF);
        for (int i = -1; i <= 1; i++) {
            circle(canvas, cx + i * 6, 168, 2, 0xFFEDEEF0);
        }
        circle(canvas, cx, 212, 20, 0xCC24272C);
        round(canvas, cx - 7, 207, 14, 10, 3, 0xFFEDEEF0);
    }

    // Plasma: thick black liquid flowing inward from the right edge with a glass tube inside.
    private void drawPlasma(Canvas canvas, int w, int h) {
        final float tubeWidth = 42f * mScale;
        final float tubeHeight = 176f * mScale;
        final float gap = 9f * mScale;
        final float pad = 18f * mScale;
        final float depth = gap * 2f + tubeWidth;
        final float flare = Math.min(38f * mScale, (h - tubeHeight - pad * 2f) * 0.5f);
        final float midY = h * 0.5f;
        final float from = midY - tubeHeight * 0.5f - pad;
        final float to = midY + tubeHeight * 0.5f + pad;
        final float round = 0.6f;
        final float across = Math.min(32f * mScale, 0.62f * depth);
        final float along = Math.min(32f * mScale, (to - from) * 0.5f);
        final float open = Math.min(flare, depth - across);
        final float slope = 0.5f;
        final float fall = slope * (depth - across - open);
        final float beyond = 4f * mScale;

        // Build contour flowing out from the left edge, then mirror onto the actual right edge.
        mPath.rewind();
        mPath.moveTo(-beyond, from - flare);
        mPath.lineTo(0f, from - flare);
        mPath.cubicTo(0f, from - flare + round * flare,
                open - round * open, from - slope * round * open, open, from);
        mPath.lineTo(depth - across, from + fall);
        mPath.cubicTo(depth - across + round * across, from + fall + slope * round * across,
                depth, from + along - round * along, depth, from + along);
        mPath.lineTo(depth, to - along);
        mPath.cubicTo(depth, to - along + round * along,
                depth - across + round * across, to - fall - slope * round * across,
                depth - across, to - fall);
        mPath.lineTo(open, to);
        mPath.cubicTo(open - round * open, to + slope * round * open,
                0f, to + flare - round * flare, 0f, to + flare);
        mPath.lineTo(-beyond, to + flare);
        mPath.close();

        canvas.save();
        canvas.translate(w, 0f);
        canvas.scale(-1f, 1f);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(Color.BLACK);
        canvas.drawPath(mPath, mPaint);

        // Subtle lit edge clipped to the inside of the liquid contour.
        canvas.save();
        canvas.clipPath(mPath);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.5f * mScale));
        mPaint.setShader(new LinearGradient(0f, from, 0f, to,
                new int[]{0x73FFFFFF, 0x1AFFFFFF, 0x33FFFFFF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawPath(mPath, mPaint);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        canvas.restore();
        canvas.restore();

        // Glass tube with dark empty track, white liquid fill, and high-contrast dot markers.
        final float tubeLeft = w - gap - tubeWidth;
        final float tubeTop = midY - tubeHeight * 0.5f;
        final float r = tubeWidth * 0.5f;
        mPaint.setColor(0xFF2E2E2E);
        mRect.set(tubeLeft, tubeTop, tubeLeft + tubeWidth, tubeTop + tubeHeight);
        canvas.drawRoundRect(mRect, r, r, mPaint);

        final float level = LEVELS[0];
        canvas.save();
        canvas.clipRect(tubeLeft, tubeTop + tubeHeight * (1f - level),
                tubeLeft + tubeWidth, tubeTop + tubeHeight);
        mPaint.setColor(Color.WHITE);
        canvas.drawRoundRect(mRect, r, r, mPaint);
        canvas.restore();

        final float cx = tubeLeft + tubeWidth * 0.5f;
        mPaint.setColor(Color.WHITE);
        canvas.drawCircle(cx, tubeTop + 20f * mScale, 4f * mScale, mPaint);
        mPaint.setColor(Color.BLACK);
        canvas.drawCircle(cx, tubeTop + tubeHeight - 20f * mScale, 5f * mScale, mPaint);
    }

    /** A pill with its fill rising from the bottom to the given fraction. */
    private void pill(Canvas canvas, float x, float y, float width, float height, int track,
            int fill, float level, int outline) {
        final float r = width / 2;
        round(canvas, x, y, width, height, r, track);
        canvas.save();
        mRect.set(d(x), d(y), d(x + width), d(y + height));
        canvas.clipRect(mRect.left, mRect.bottom - d(height * level), mRect.right, mRect.bottom);
        round(canvas, x, y, width, height, r, fill);
        canvas.restore();
        if (outline != 0) {
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(Math.max(1f, d(1)));
            mPaint.setColor(outline);
            mRect.set(d(x), d(y), d(x + width), d(y + height));
            canvas.drawRoundRect(mRect, d(r), d(r), mPaint);
            mPaint.setStyle(Paint.Style.FILL);
        }
    }

    private void round(Canvas canvas, float x, float y, float width, float height, float radius,
            int color) {
        mPaint.setColor(color);
        mRect.set(d(x), d(y), d(x + width), d(y + height));
        canvas.drawRoundRect(mRect, d(radius), d(radius), mPaint);
    }

    private void circle(Canvas canvas, float cx, float cy, float radius, int color) {
        mPaint.setColor(color);
        canvas.drawCircle(d(cx), d(cy), d(radius), mPaint);
    }

    // The stream icon: a dot for a speaker, which is enough at this size.
    private void icon(Canvas canvas, float cx, float cy, float radius, int color) {
        circle(canvas, cx, cy, radius, color);
    }

    private static int alpha(int color, float alpha) {
        return Color.argb(Math.round(Color.alpha(color) * alpha), Color.red(color),
                Color.green(color), Color.blue(color));
    }
}
