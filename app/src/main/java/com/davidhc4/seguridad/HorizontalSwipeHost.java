package com.davidhc4.seguridad;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.SeekBar;

/** Two retained pages with a horizontal drag gesture that leaves vertical scrolling to each page. */
public final class HorizontalSwipeHost extends FrameLayout {
    public interface Listener { void onTabSettled(int tab); }

    private View[] pages;
    private Listener listener;
    private int currentTab;
    private final int touchSlop;
    private final int minimumFlingVelocity;
    private final int maximumFlingVelocity;
    private float downX, downY, lastX;
    private boolean horizontalControlAtDown, verticalGesture, dragging;
    private int dragTarget = -1;
    private VelocityTracker velocityTracker;
    private ValueAnimator animator;

    public HorizontalSwipeHost(Context context) {
        super(context);
        ViewConfiguration config = ViewConfiguration.get(context);
        touchSlop = config.getScaledTouchSlop();
        minimumFlingVelocity = config.getScaledMinimumFlingVelocity();
        maximumFlingVelocity = config.getScaledMaximumFlingVelocity();
        setClipChildren(true);
        setClipToPadding(true);
    }

    public void setPages(View first, View second, int initialTab, Listener callback) {
        removeAllViews();
        pages = new View[]{first, second};
        currentTab = initialTab == 1 ? 1 : 0;
        listener = callback;
        for (int i = 0; i < pages.length; i++) {
            addView(pages[i], new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setPageVisible(i == currentTab, pages[i]);
            pages[i].setTranslationX(0f);
            pages[i].setAlpha(1f);
        }
    }

    public int getCurrentTab() { return currentTab; }

    public void replacePage(int tab, View page) {
        if (pages == null || tab < 0 || tab >= pages.length || page == null) return;
        View previous = pages[tab];
        int index = indexOfChild(previous);
        removeView(previous);
        pages[tab] = page;
        addView(page, Math.max(0, index), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        boolean visible = tab == currentTab;
        setPageVisible(visible, page);
        page.setTranslationX(0f);
        page.setAlpha(1f);
    }

    /** Select a tab from the capsule. */
    public void selectTab(int tab, boolean animated) {
        int target = tab == 1 ? 1 : 0;
        if (pages == null || target == currentTab) return;
        cancelAnimator();
        for (int i = 0; i < pages.length; i++) {
            pages[i].setTranslationX(0f);
            pages[i].setAlpha(1f);
            setPageVisible(i == currentTab, pages[i]);
        }
        if (!animated || !ValueAnimator.areAnimatorsEnabled() || getWidth() <= 0) {
            completeSelection(target);
            return;
        }
        float direction = target > currentTab ? 1f : -1f;
        View oldPage = pages[currentTab];
        View newPage = pages[target];
        newPage.setVisibility(VISIBLE);
        newPage.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        newPage.setTranslationX(direction * getWidth());
        newPage.setAlpha(1f);
        animatePages(oldPage, newPage, -direction * getWidth(), 0f, target, 230);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (pages == null || pages.length != 2) return false;
        if (dragging) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = event.getX();
                downY = event.getY();
                horizontalControlAtDown = isHorizontalInputAt(downX, downY);
                verticalGesture = false;
                dragging = false;
                dragTarget = -1;
                obtainVelocityTracker().addMovement(event);
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (horizontalControlAtDown || verticalGesture) return false;
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                    verticalGesture = true;
                    recycleVelocityTracker();
                    return false;
                }
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    int target = dx < 0 ? 1 : 0;
                    if (target == currentTab) return false;
                    startDrag(target, dx);
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                recycleVelocityTracker();
                return false;
            default:
                return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (pages == null || !dragging) return true;
        obtainVelocityTracker().addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                updateDrag(event.getX());
                return true;
            case MotionEvent.ACTION_UP:
                updateDrag(event.getX());
                finishDrag(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                finishDrag(true);
                return true;
            default:
                return true;
        }
    }

    private void startDrag(int target, float dx) {
        cancelAnimator();
        dragging = true;
        dragTarget = target;
        requestDisallowInterceptTouchEvent(true);
        float direction = target > currentTab ? 1f : -1f;
        pages[target].setVisibility(VISIBLE);
        pages[target].setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        pages[currentTab].setTranslationX(0f);
        pages[target].setTranslationX(direction * getWidth());
        pages[currentTab].setAlpha(1f);
        pages[target].setAlpha(1f);
        updateDrag(lastX + dx);
    }

    private void updateDrag(float x) {
        float dx = x - downX;
        float width = Math.max(1, getWidth());
        float direction = dragTarget > currentTab ? 1f : -1f;
        float bounded = direction > 0 ? Math.max(-width, Math.min(0f, dx))
                : Math.max(0f, Math.min(width, dx));
        pages[currentTab].setTranslationX(bounded);
        pages[dragTarget].setTranslationX(bounded + direction * width);
        lastX = x;
    }

    private void finishDrag(boolean cancelled) {
        if (!dragging) return;
        float dx = pages[currentTab].getTranslationX();
        float velocity = 0f;
        if (velocityTracker != null) {
            velocityTracker.computeCurrentVelocity(1000, maximumFlingVelocity);
            velocity = velocityTracker.getXVelocity();
        }
        float width = Math.max(1, getWidth());
        boolean flungToTarget = (dragTarget == 1 && velocity < -minimumFlingVelocity * 2) ||
                (dragTarget == 0 && velocity > minimumFlingVelocity * 2);
        boolean commit = !cancelled && (Math.abs(dx) >= width * .32f || flungToTarget);
        int target = commit ? dragTarget : currentTab;
        View oldPage = pages[currentTab];
        View newPage = pages[dragTarget];
        float direction = dragTarget > currentTab ? 1f : -1f;
        float oldEnd = commit ? -direction * width : 0f;
        float newEnd = commit ? 0f : direction * width;
        dragging = false;
        recycleVelocityTracker();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            oldPage.setTranslationX(oldEnd);
            newPage.setTranslationX(newEnd);
            completeSelection(target);
            return;
        }
        animatePages(oldPage, newPage, oldEnd, newEnd, target, 180);
    }

    private void animatePages(View oldPage, View newPage, float oldEnd, float newEnd, int target, long duration) {
        float oldStart = oldPage.getTranslationX();
        float newStart = newPage.getTranslationX();
        cancelAnimator();
        ValueAnimator current = ValueAnimator.ofFloat(0f, 1f);
        animator = current;
        current.setDuration(duration);
        current.setInterpolator(new PathInterpolator(.2f, 0f, .1f, 1f));
        current.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            oldPage.setTranslationX(oldStart + (oldEnd - oldStart) * f);
            newPage.setTranslationX(newStart + (newEnd - newStart) * f);
        });
        current.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (animator != current) return;
                animator = null;
                completeSelection(target);
            }
        });
        current.start();
    }

    private void completeSelection(int target) {
        if (pages == null) return;
        currentTab = target == 1 ? 1 : 0;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setTranslationX(0f);
            pages[i].setAlpha(1f);
            setPageVisible(i == currentTab, pages[i]);
        }
        dragTarget = -1;
        if (listener != null) listener.onTabSettled(currentTab);
    }

    private void setPageVisible(boolean visible, View page) {
        page.setVisibility(visible ? VISIBLE : INVISIBLE);
        page.setImportantForAccessibility(visible
                ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    private boolean isHorizontalInputAt(float x, float y) {
        if (pages == null) return false;
        for (View page : pages) {
            if (page.getVisibility() != VISIBLE) continue;
            View found = findHorizontalInput(page, x - page.getLeft() + page.getScrollX(),
                    y - page.getTop() + page.getScrollY());
            if (found != null) return true;
        }
        return false;
    }

    private View findHorizontalInput(View view, float x, float y) {
        if (view.getVisibility() != VISIBLE || x < 0 || y < 0 || x >= view.getWidth() || y >= view.getHeight()) return null;
        if (view instanceof EditText || view instanceof SeekBar || view instanceof HorizontalScrollView) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                float cx = x - child.getLeft() + group.getScrollX();
                float cy = y - child.getTop() + group.getScrollY();
                View found = findHorizontalInput(child, cx, cy);
                if (found != null) return found;
            }
        }
        return null;
    }

    private VelocityTracker obtainVelocityTracker() {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        return velocityTracker;
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator old = animator;
            animator = null;
            old.cancel();
        }
    }
}
