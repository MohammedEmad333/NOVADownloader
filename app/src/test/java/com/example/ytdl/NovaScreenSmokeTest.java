package com.example.ytdl;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.ListView;
import android.widget.FrameLayout;
import android.widget.BaseAdapter;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class NovaScreenSmokeTest {
    private static boolean hasText(final View view, final String expected) {
        if (view instanceof TextView
                && expected.contentEquals(((TextView) view).getText())) return true;
        // ListView keeps headers in its adapter until its first layout pass.
        // Inspect adapter headers too, so smoke tests represent the new
        // scrollable screen hierarchy without requiring a physical display.
        if (view instanceof ListView) {
            final ListView list = (ListView) view;
            for (int i = 0; i < list.getHeaderViewsCount(); i++) {
                if (hasText(list.getAdapter().getView(i, null, list), expected)) {
                    return true;
                }
            }
        }
        if (!(view instanceof ViewGroup)) return false;
        final ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (hasText(group.getChildAt(i), expected)) return true;
        }
        return false;
    }

    @Test public void mainScreenShowsThreeDestinationsAndDiscovery() {
        final MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();
        final View root = activity.findViewById(android.R.id.content);
        assertNotNull(root);
        assertTrue(hasText(root, "NOVA"));
        assertTrue(hasText(root, "Explore"));
        assertTrue(hasText(root, "Transfers"));
        assertTrue(hasText(root, "Library"));
        assertTrue(hasText(root, "Find it. Save it."));
        assertTrue(hasText(root, "In motion"));
        assertTrue(hasText(root, "Discover media  →"));
    }

    @Test public void bothMainPagesUseScrollableListsWithHeaders() {
        final MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();
        final View root = activity.findViewById(android.R.id.content);
        final java.util.List<ListView> lists = new java.util.ArrayList<>();
        collectLists(root, lists);
        assertEquals(2, lists.size());
        for (final ListView list : lists) {
            assertEquals(1, list.getHeaderViewsCount());
            assertTrue(list.getAdapter().getCount() > 0);
        }
    }

    private static void collectLists(final View node, final java.util.List<ListView> lists) {
        if (node instanceof ListView) lists.add((ListView) node);
        if (!(node instanceof ViewGroup)) return;
        final ViewGroup group = (ViewGroup) node;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectLists(group.getChildAt(i), lists);
        }
    }

    @Test public void listHeaderPositionNeverSelectsWrongFormat() {
        assertEquals(-1, MainActivity.optionIndexForListPosition(0, 1, 3));
        assertEquals(0, MainActivity.optionIndexForListPosition(1, 1, 3));
        assertEquals(2, MainActivity.optionIndexForListPosition(3, 1, 3));
        assertEquals(-1, MainActivity.optionIndexForListPosition(4, 1, 3));
        assertEquals(-1, MainActivity.optionIndexForListPosition(0, 1, 0));
    }

    @Test public void navigationDestinationsAreReusedSafely() {
        final MainActivity activity = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().get();
        final android.content.Intent toTransfers = NovaNavigation.mainIntent(
                activity, NovaNavigation.TRANSFERS);
        assertEquals(NovaNavigation.TRANSFERS,
                NovaNavigation.requestedDestination(toTransfers));
        assertTrue((toTransfers.getFlags() & android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0);
        assertEquals(-1, NovaNavigation.requestedDestination(null));
        assertEquals(-1, NovaNavigation.requestedDestination(new android.content.Intent()));
        final android.content.Intent invalid = new android.content.Intent()
                .putExtra(NovaNavigation.EXTRA_DESTINATION, 404);
        assertEquals(-1, NovaNavigation.requestedDestination(invalid));
    }

    @Test public void libraryShowsSharedNavigationAndGridToggle() {
        final HistoryActivity activity = Robolectric.buildActivity(HistoryActivity.class)
                .create().start().resume().get();
        final View root = activity.findViewById(android.R.id.content);
        assertTrue(hasText(root, "Explore"));
        assertTrue(hasText(root, "Transfers"));
        assertTrue(hasText(root, "Library"));
        assertTrue(hasText(root, "Grid view"));
    }

    @Test public void libraryShowsBrandAndEmptyState() {
        final HistoryActivity activity = Robolectric.buildActivity(HistoryActivity.class)
                .create().start().resume().get();
        final View root = activity.findViewById(android.R.id.content);
        assertNotNull(root);
        assertTrue(hasText(root, "Your collection"));
        assertTrue(hasText(root, "NOVA / YOUR LIBRARY"));
    }

    @Test public void libraryLeavesSpaceForResultsOnShortScreens() {
        var controller = Robolectric.buildActivity(HistoryActivity.class).create().start().resume();
        HistoryActivity activity = controller.get();
        ViewGroup content = activity.findViewById(android.R.id.content);
        ViewGroup screen = (ViewGroup) content.getChildAt(0);
        for (int[] size : new int[][]{{320, 480}, {568, 280}, {800, 1000}}) {
            int w = Ui.dp(activity, size[0]), h = Ui.dp(activity, size[1]);
            screen.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            screen.layout(0, 0, w, h);
            assertTrue(screen.getChildAt(0) instanceof android.widget.ScrollView);
            assertTrue(screen.getChildAt(0).getHeight() <= h / 2);
            assertTrue(Math.max(screen.getChildAt(1).getHeight(), screen.getChildAt(2).getHeight())
                    >= Ui.dp(activity, 48));
            assertTrue(screen.getChildAt(3).getBottom() <= h);
        }
        controller.pause().stop().destroy();
    }

    @Test public void emptyTransfersHasInsetCardAndNoClearHistoryAction() {
        var controller = Robolectric.buildActivity(MainActivity.class,
                NovaNavigation.mainIntent(org.robolectric.RuntimeEnvironment.getApplication(),
                        NovaNavigation.TRANSFERS)).create().start().resume();
        MainActivity activity = controller.get();
        java.util.List<ListView> lists = new java.util.ArrayList<>();
        collectLists(activity.findViewById(android.R.id.content), lists);
        ListView queue = lists.get(1);
        android.widget.ListAdapter adapter = queue.getAdapter();
        View footer = adapter.getView(adapter.getCount() - 1, null, queue);
        assertEquals(View.GONE, footer.getVisibility());
        ViewGroup row = (ViewGroup) adapter.getView(queue.getHeaderViewsCount(), null, queue);
        assertTrue(hasText(row, "No downloads yet"));
        assertEquals(Ui.dp(activity, 18), row.getPaddingLeft());
        assertEquals(row.getPaddingLeft(), row.getPaddingRight());
        ViewGroup card = (ViewGroup) row.getChildAt(0);
        card.getChildAt(card.getChildCount() - 1).performClick();
        assertEquals(View.GONE, queue.getVisibility());
        assertEquals(View.VISIBLE, lists.get(0).getVisibility());
        controller.pause().stop().destroy();
    }
}
