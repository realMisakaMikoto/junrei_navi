package cn.anitabi.navigator.ui.copy

/** What navigation says about itself: why it waits or stopped, and what was kept. One sentence each. */
object NavigationMessageCopy {
    const val EDIT_REFUSED = "行程刚有变化，改动没有保存，请再试一次"
    const val EDIT_CLOSED = "后面的地点现在不能改了，改动没有保存"
    const val EDIT_SAVED_STOPPED = "改动已经保存，但导航停了，可以从这里继续"
}
