package com.jayesh.voltdex.ui.navigation

import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.jayesh.voltdex.ui.screens.AdminScreen
import com.jayesh.voltdex.ui.screens.BrandsScreen
import com.jayesh.voltdex.ui.screens.HomeScreen
import com.jayesh.voltdex.ui.screens.ProductDetailsScreen
import com.jayesh.voltdex.ui.screens.SavedProductsScreen
import com.jayesh.voltdex.ui.screens.SearchScreen
import com.jayesh.voltdex.ui.screens.SettingsScreen
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import com.jayesh.voltdex.viewmodel.AdminViewModel
import com.jayesh.voltdex.viewmodel.HomeViewModel
import com.jayesh.voltdex.viewmodel.ProductDetailsViewModel
import com.jayesh.voltdex.viewmodel.SavedProductsViewModel
import com.jayesh.voltdex.viewmodel.SearchViewModel
import com.jayesh.voltdex.viewmodel.SettingsViewModel

enum class BottomNavDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME(
        route = "home",
        label = "Home",
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home
    ),
    SAVED(
        route = "saved",
        label = "Saved",
        selectedIcon = Icons.Filled.Bookmark,
        unselectedIcon = Icons.Outlined.BookmarkBorder
    ),
    ADMIN(
        route = "admin",
        label = "Admin",
        selectedIcon = Icons.Filled.AdminPanelSettings,
        unselectedIcon = Icons.Outlined.AdminPanelSettings
    ),
    SETTINGS(
        route = "settings",
        label = "Settings",
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
}

object VoltDexRoutes {
    const val BRANDS = "brands"
    const val SEARCH_PATTERN =
        "search?query={query}&companyId={companyId}&category={category}&autoFocus={autoFocus}"
    const val PRODUCT_DETAIL_PATTERN = "product/{productId}"

    fun search(
        query: String = "",
        companyId: Long? = null,
        category: String? = null,
        autoFocus: Boolean = false
    ): String {
        val encodedQuery = Uri.encode(query)
        val encodedCategory = Uri.encode(category.orEmpty())
        val companyArg = companyId ?: -1L
        return "search?query=$encodedQuery&companyId=$companyArg&category=$encodedCategory&autoFocus=$autoFocus"
    }

    fun productDetail(productId: Long): String = "product/$productId"
}

@Composable
fun VoltDexApp(
    userId: String = "",
    userEmail: String? = null,
    isOwner: Boolean = false,
    onSignOut: () -> Unit = {}
) {
    // Key navigation graph by userId + isOwner so switching accounts or losing owner
    // privilege immediately discards the entire previous back stack.
    androidx.compose.runtime.key(userId, isOwner) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val visibleDestinations = if (isOwner) {
        BottomNavDestination.entries
    } else {
        BottomNavDestination.entries.filterNot { it == BottomNavDestination.ADMIN }
    }
    val topLevelRoutes = visibleDestinations.map { it.route }.toSet()
    val showBottomBar = currentDestination?.route in topLevelRoutes

    // Preserve tab state and scroll positions across bottom bar switches
    val homeViewModel: HomeViewModel = viewModel(key = "home_$userId")
    val savedViewModel: SavedProductsViewModel = viewModel(key = "saved_$userId")
    val settingsViewModel: SettingsViewModel = viewModel(key = "settings_$userId")

    val homeListState = rememberLazyListState()
    val savedListState = rememberLazyListState()
    val settingsListState = rememberLazyListState()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (showBottomBar) {
                androidx.compose.foundation.layout.Column {
                    HorizontalDivider(color = VoltDexThemeTokens.colors.border)
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        visibleDestinations.forEach { destination ->
                            val selected = currentDestination?.hierarchy?.any {
                                it.route == destination.route
                            } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) {
                                            destination.selectedIcon
                                        } else {
                                            destination.unselectedIcon
                                        },
                                        contentDescription = destination.label
                                    )
                                },
                                label = {
                                    Text(
                                        text = destination.label,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = VoltDexThemeTokens.colors.secondaryText,
                                    unselectedTextColor = VoltDexThemeTokens.colors.secondaryText
                                )
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = BottomNavDestination.HOME.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            enterTransition = { fadeIn(animationSpec = tween(durationMillis = 180)) },
            exitTransition = { fadeOut(animationSpec = tween(durationMillis = 180)) },
            popEnterTransition = { fadeIn(animationSpec = tween(durationMillis = 180)) },
            popExitTransition = { fadeOut(animationSpec = tween(durationMillis = 180)) }
        ) {
            composable(BottomNavDestination.HOME.route) {
                val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
                HomeScreen(
                    uiState = uiState,
                    listState = homeListState,
                    onSearchBarClick = {
                        navController.navigate(VoltDexRoutes.search(autoFocus = true))
                    },
                    onRecentSearchClick = { query ->
                        navController.navigate(VoltDexRoutes.search(query = query, autoFocus = false))
                    },
                    onRemoveRecentSearch = homeViewModel::removeRecentSearch,
                    onClearRecentSearches = homeViewModel::clearRecentSearches,
                    onBrandClick = { company ->
                        navController.navigate(
                            VoltDexRoutes.search(companyId = company.id, autoFocus = false)
                        )
                    },
                    onViewAllBrandsClick = {
                        navController.navigate(VoltDexRoutes.BRANDS)
                    },
                    onCategoryClick = { category ->
                        navController.navigate(
                            VoltDexRoutes.search(category = category.name, autoFocus = false)
                        )
                    },
                    onRetry = homeViewModel::loadHomeData,
                    onRetrySync = homeViewModel::retrySync
                )
            }

            composable(VoltDexRoutes.BRANDS) {
                val uiState by homeViewModel.uiState.collectAsStateWithLifecycle()
                BrandsScreen(
                    uiState = uiState,
                    onBack = { navController.popBackStack() },
                    onBrandClick = { company ->
                        navController.navigate(
                            VoltDexRoutes.search(companyId = company.id, autoFocus = false)
                        )
                    },
                    onRetry = homeViewModel::loadHomeData
                )
            }

            composable(
                route = VoltDexRoutes.SEARCH_PATTERN,
                arguments = listOf(
                    navArgument("query") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("companyId") {
                        type = NavType.LongType
                        defaultValue = -1L
                    },
                    navArgument("category") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("autoFocus") {
                        type = NavType.BoolType
                        defaultValue = false
                    }
                )
            ) { backStackEntry ->
                val initialQuery = backStackEntry.arguments?.getString("query").orEmpty()
                val rawCompanyId = backStackEntry.arguments?.getLong("companyId") ?: -1L
                val initialCompanyId = rawCompanyId.takeIf { it > 0L }
                val initialCategory = backStackEntry.arguments?.getString("category")
                    ?.takeIf { it.isNotBlank() }
                val autoFocus = backStackEntry.arguments?.getBoolean("autoFocus") ?: false

                val searchViewModel: SearchViewModel = viewModel(backStackEntry)
                LaunchedEffect(Unit) {
                    searchViewModel.initialize(
                        initialQuery = initialQuery,
                        initialCompanyId = initialCompanyId,
                        initialCategory = initialCategory
                    )
                }

                val uiState by searchViewModel.uiState.collectAsStateWithLifecycle()
                SearchScreen(
                    uiState = uiState,
                    autoFocusKeyboard = autoFocus,
                    onBack = { navController.popBackStack() },
                    onQueryChange = searchViewModel::onQueryChange,
                    onClearQuery = searchViewModel::onClearQuery,
                    onSearchSubmitted = searchViewModel::onSearchSubmitted,
                    onBrandSelected = searchViewModel::onBrandFilterSelected,
                    onCategorySelected = searchViewModel::onCategoryFilterSelected,
                    onColourSelected = searchViewModel::onColourFilterSelected,
                    onPriceSelected = searchViewModel::onPriceFilterSelected,
                    onSortSelected = searchViewModel::onSortSelected,
                    onClearAllFilters = searchViewModel::clearAllFilters,
                    onLoadNextPage = searchViewModel::loadNextPage,
                    onProductClick = { productId ->
                        searchViewModel.onProductOpened()
                        navController.navigate(VoltDexRoutes.productDetail(productId))
                    },
                    onToggleFavourite = searchViewModel::toggleFavourite,
                    onRetry = searchViewModel::retry
                )
            }

            composable(
                route = VoltDexRoutes.PRODUCT_DETAIL_PATTERN,
                arguments = listOf(
                    navArgument("productId") { type = NavType.LongType }
                )
            ) { backStackEntry ->
                val productId = backStackEntry.arguments?.getLong("productId") ?: -1L
                val detailsViewModel: ProductDetailsViewModel = viewModel(backStackEntry)
                LaunchedEffect(productId) {
                    detailsViewModel.loadProduct(productId)
                }

                val uiState by detailsViewModel.uiState.collectAsStateWithLifecycle()
                ProductDetailsScreen(
                    uiState = uiState,
                    onBack = { navController.popBackStack() },
                    onToggleFavourite = detailsViewModel::toggleFavourite,
                    onBuildShareText = detailsViewModel::buildShareText,
                    onRetry = detailsViewModel::retry
                )
            }

            composable(BottomNavDestination.SAVED.route) {
                val uiState by savedViewModel.uiState.collectAsStateWithLifecycle()
                SavedProductsScreen(
                    uiState = uiState,
                    listState = savedListState,
                    onQueryChange = savedViewModel::onQueryChange,
                    onProductClick = { productId ->
                        navController.navigate(VoltDexRoutes.productDetail(productId))
                    },
                    onRemoveFavourite = savedViewModel::removeFavourite
                )
            }

            if (isOwner) {
                composable(BottomNavDestination.ADMIN.route) {
                    val adminViewModel: AdminViewModel = viewModel(key = "admin_$userId")
                    val adminUiState by adminViewModel.uiState.collectAsStateWithLifecycle()
                    AdminScreen(
                        uiState = adminUiState,
                        viewModel = adminViewModel,
                        onReturnToCatalogue = {
                            navController.navigate(BottomNavDestination.HOME.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = false
                                }
                                launchSingleTop = true
                            }
                        },
                        onSignOut = onSignOut
                    )
                }
            }

            composable(BottomNavDestination.SETTINGS.route) {
                val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
                SettingsScreen(
                    uiState = uiState,
                    listState = settingsListState,
                    onSelectTheme = settingsViewModel::setThemeMode,
                    onClearSearchHistory = settingsViewModel::clearSearchHistory,
                    onCheckForUpdates = settingsViewModel::checkForUpdates,
                    signedInEmail = userEmail,
                    onSignOut = onSignOut
                )
            }
        }
    }
    }
}
