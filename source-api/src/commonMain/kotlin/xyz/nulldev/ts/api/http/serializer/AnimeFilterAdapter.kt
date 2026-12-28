package xyz.nulldev.ts.api.http.serializer

import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.source.model.Filter

// Anikku uses type aliases here. Keep the two extension hierarchies independent and share
// Komikku's saved-search encoding by adapting only the state consumed by FilterSerializer.
@Suppress("UNCHECKED_CAST")
internal fun AnimeFilter<*>.asSourceFilter(): Filter<Any?> {
    val filter: Filter<*> = when (this) {
        is AnimeFilter.Header -> Filter.Header(name)
        is AnimeFilter.Separator -> Filter.Separator(name)
        is AnimeFilter.Select<*> -> object : Filter.Select<String>(name, values.map { it.toString() }.toTypedArray(), state) {}
        is AnimeFilter.Text -> object : Filter.Text(name, state) {}
        is AnimeFilter.CheckBox -> object : Filter.CheckBox(name, state) {}
        is AnimeFilter.TriState -> object : Filter.TriState(name, state) {}
        is AnimeFilter.Group<*> -> object : Filter.Group<Filter<*>?>(
            name,
            state.map { (it as? AnimeFilter<*>)?.asSourceFilter() },
        ) {}
        is AnimeFilter.Sort -> object : Filter.Sort(
            name,
            values,
            state?.let { Filter.Sort.Selection(it.index, it.ascending) },
        ) {}
        is AnimeFilter.AutoComplete -> object : Filter.AutoComplete(
            name,
            hint,
            values,
            skipAutoFillTags,
            validPrefixes,
            state,
        ) {}
    }
    return filter as Filter<Any?>
}

internal fun AnimeFilter<*>.restoreState(filter: Filter<*>) {
    when (this) {
        is AnimeFilter.Header, is AnimeFilter.Separator -> Unit
        is AnimeFilter.Select<*> -> state = (filter as Filter.Select<*>).state
        is AnimeFilter.Text -> state = (filter as Filter.Text).state
        is AnimeFilter.CheckBox -> state = (filter as Filter.CheckBox).state
        is AnimeFilter.TriState -> state = (filter as Filter.TriState).state
        is AnimeFilter.AutoComplete -> state = (filter as Filter.AutoComplete).state
        is AnimeFilter.Sort -> state = (filter as Filter.Sort).state?.let {
            AnimeFilter.Sort.Selection(it.index, it.ascending)
        }
        is AnimeFilter.Group<*> -> state.zip((filter as Filter.Group<*>).state).forEach { (child, saved) ->
            if (child is AnimeFilter<*> && saved is Filter<*>) child.restoreState(saved)
        }
    }
}
