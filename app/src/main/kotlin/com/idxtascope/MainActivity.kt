package com.idxtascope

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.graphics.Color
import com.idxtascope.ui.AboutScreen
import com.idxtascope.ui.AppTheme
import com.idxtascope.ui.GlassBackground
import com.idxtascope.ui.glassFill
import androidx.activity.viewModels
import com.idxtascope.ui.DetailPane
import com.idxtascope.ui.StockbitScreen
import com.idxtascope.ui.StocksViewModel
import com.idxtascope.ui.WatchlistPane

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class MainActivity : ComponentActivity() {
    private val vm: StocksViewModel by viewModels()

    override fun onStart() { super.onStart(); vm.setActive(true) }
    override fun onStop() { vm.setActive(false); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                GlassBackground { AppRoot(calculateWindowSizeClass(this).widthSizeClass) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(width: WindowWidthSizeClass, vm: StocksViewModel = viewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }            // 0 = Market, 1 = Stockbit, 2 = About
    var phoneDetail by rememberSaveable { mutableStateOf(false) } // phone only: list vs detail
    val wide = width != WindowWidthSizeClass.Compact              // tablets, foldables, landscape
    val snack = remember { SnackbarHostState() }
    val selected = st.items.firstOrNull { it.symbol == st.selected }
    val liveText = when {
        !st.live -> "Live updates off"
        st.marketOpen -> "Live · updates every 15 s · data delayed ~10 min"
        else -> "Market closed · showing last close"
    }

    LaunchedEffect(st.message) {
        st.message?.let { snack.showSnackbar(it); vm.clearMessage() }
    }
    BackHandler(enabled = !wide && tab == 0 && phoneDetail) { phoneDetail = false }

    val market: @Composable (Modifier) -> Unit = { mod ->
        if (wide) {
            Row(mod) {
                WatchlistPane(
                    st.items, st.selected, highlightSelected = true,
                    onSelect = vm::select, onAdd = vm::add, onRefresh = vm::refresh,
                    live = st.live, marketOpen = st.marketOpen, onToggleLive = vm::toggleLive,
                    modifier = Modifier.width(380.dp).fillMaxHeight(),
                )
                VerticalDivider()
                DetailPane(
                    selected, st.range, vm::setRange, vm::remove, onRetry = vm::refresh, onBack = null, liveStatus = liveText,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        } else if (phoneDetail && selected != null) {
            DetailPane(
                selected, st.range, vm::setRange,
                onRemove = { vm.remove(it); phoneDetail = false },
                onRetry = vm::refresh, onBack = { phoneDetail = false }, liveStatus = liveText, modifier = mod,
            )
        } else {
            WatchlistPane(
                st.items, st.selected, highlightSelected = false,
                onSelect = { vm.select(it); phoneDetail = true },
                onAdd = vm::add, onRefresh = vm::refresh,
                live = st.live, marketOpen = st.marketOpen, onToggleLive = vm::toggleLive, modifier = mod,
            )
        }
    }
    val content: @Composable (Modifier) -> Unit = { mod ->
        when (tab) {
            0 -> market(mod)
            1 -> StockbitScreen(selected?.symbol, mod)
            else -> AboutScreen(st.update, onCheck = { vm.checkUpdate(manual = true) }, onInstall = vm::downloadAndInstall, modifier = mod)
        }
    }

    if (wide) {
        Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = Color.Transparent) { pad ->
            Row(Modifier.fillMaxSize().padding(pad)) {
                NavigationRail(containerColor = Color.Transparent) {
                    NavigationRailItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Home, "Market") }, label = { Text("Market") })
                    NavigationRailItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Lock, "Stockbit") }, label = { Text("Stockbit") })
                    NavigationRailItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Info, "About") }, label = { Text("About") })
                }
                content(Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(containerColor = glassFill()) {
                    NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Home, "Market") }, label = { Text("Market") })
                    NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Lock, "Stockbit") }, label = { Text("Stockbit") })
                    NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Info, "About") }, label = { Text("About") })
                }
            },
        ) { pad -> content(Modifier.fillMaxSize().padding(pad)) }
    }
}
