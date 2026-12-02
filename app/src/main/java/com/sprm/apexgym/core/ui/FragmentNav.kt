package com.sprm.apexgym.core.ui

import androidx.annotation.IdRes
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.sprm.apexgym.R

fun FragmentManager.navigateToSubscreen(
    target: Fragment,
    @IdRes containerId: Int = R.id.fragment_container,
    tag: String? = null,
    currentToHide: Fragment? = null
) {
    if (isStateSaved) return
    val tx = beginTransaction()
        .setReorderingAllowed(true)
        .setCustomAnimations(
            R.anim.nav_enter,
            R.anim.nav_exit,
            R.anim.nav_pop_enter,
            R.anim.nav_pop_exit
        )
    if (currentToHide != null && currentToHide.isAdded) {
        tx.hide(currentToHide)
        tx.add(containerId, target, tag)
    } else {
        tx.replace(containerId, target, tag)
    }
    tx.addToBackStack(tag)
    tx.commit()
}

fun Fragment.navigateToSubscreen(
    target: Fragment,
    @IdRes containerId: Int = R.id.fragment_container,
    tag: String? = null,
    hideCurrent: Boolean = true
) {
    parentFragmentManager.navigateToSubscreen(
        target = target,
        containerId = containerId,
        tag = tag,
        currentToHide = if (hideCurrent) this else null
    )
}

fun FragmentManager.popSeguro() {
    if (isStateSaved || backStackEntryCount == 0) return
    popBackStack()
}

fun Fragment.popSeguro() {
    if (!isAdded) return
    parentFragmentManager.popSeguro()
}
