import unittest
from pathlib import Path

ROOT = Path('app/src/main/java/com/friendbook/social')

class HomeScrollStability(unittest.TestCase):
    def test_warm_return_keeps_older_pages_and_does_not_force_top(self):
        home = (ROOT/'main/HomeFragment.java').read_text()
        self.assertIn('loadedPostIds.size()>PAGE || rv.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE', home)
        self.assertIn('lastDoc=previousCursor;moreAvailable=previousMore', home)
        main = (ROOT/'main/MainActivity.java').read_text()
        self.assertNotIn('.scrollToTop()', main)

    def test_feed_structural_changes_use_stable_diff_and_do_not_grow_ads_above_anchor(self):
        adapter = (ROOT/'post/FeedAdapter.java').read_text()
        structural = adapter.split('public void setPosts(', 1)[1].split('private static boolean sameReactionsSignature', 1)[0]
        self.assertNotIn('notifyDataSetChanged();', structural)
        self.assertIn('dispatchRowDiff(before,false);', structural)
        self.assertIn('private boolean canExpandWithoutJump(RecyclerView list)', adapter)
        self.assertIn('return getBindingAdapterPosition()>first;', adapter)
        self.assertIn('if(!canExpandWithoutJump(currentList)){', adapter)
        self.assertIn('itemView.postDelayed(this,200L);return;', adapter)
