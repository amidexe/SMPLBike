package com.amidexe.smplbike

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource

@Composable
internal fun SmplBikeMark(dark: Boolean, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(if (dark) R.drawable.ic_smpl_orbita_dark else R.drawable.ic_smpl_orbita_light),
        contentDescription = null,
        modifier = modifier,
    )
}
