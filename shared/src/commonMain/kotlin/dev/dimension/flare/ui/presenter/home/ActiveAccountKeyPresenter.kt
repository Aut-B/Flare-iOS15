package dev.dimension.flare.ui.presenter.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.NoActiveAccountException
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.flattenUiState
import dev.dimension.flare.ui.presenter.PresenterBase

public class ActiveAccountKeyPresenter : PresenterBase<ActiveAccountKeyState>() {
    private val accountRepository: AccountRepository by koinInject()

    @Composable
    override fun body(): ActiveAccountKeyState {
        val activeAccount by accountRepository.activeAccount.flattenUiState()
        var resolvedAccountKey by remember { mutableStateOf(PENDING_KEY) }
        val nextKey =
            when (val state = activeAccount) {
                is UiState.Success -> state.data.accountKey.toString()
                is UiState.Error -> if (state.throwable is NoActiveAccountException) GUEST_KEY else null
                is UiState.Loading -> null
            }
        if (nextKey != null && nextKey != resolvedAccountKey) {
            resolvedAccountKey = nextKey
        }
        return object : ActiveAccountKeyState {
            override val accountKey: String = resolvedAccountKey
        }
    }

    private companion object {
        const val PENDING_KEY = "pending"
        const val GUEST_KEY = "guest"
    }
}

@Immutable
public interface ActiveAccountKeyState {
    public val accountKey: String
}
