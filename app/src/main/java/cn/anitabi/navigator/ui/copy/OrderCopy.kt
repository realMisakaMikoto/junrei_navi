package cn.anitabi.navigator.ui.copy

/** What a screen reader says about a place in a list that can be put in another order. */
object OrderCopy {
    fun position(number: Int, count: Int) = "第 $number 个，共 $count 个"
}
