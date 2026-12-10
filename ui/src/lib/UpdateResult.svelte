<script>
  import { photoCount } from './importView.js';
  import { splitHref } from './route.js';
  import MatchPrompt from './MatchPrompt.svelte';
  import RenameLink from './RenameLink.svelte';

  /**
   * What a finished update or merge did (Phase 5b contract §5 Result, §7): its notes (`notes`, each as sent; none when
   * missing), the folders kept because they hold other
   * files, emptied folders that couldn't be removed, photos left behind (given up after a pause for a missing file),
   * the split species with photos to sort, and the custom-species matches (`matches`, those not decided yet on this
   * page; `onDecide(match)` when one is). For custom species in their families (contract §7): what placing did
   * (`placed`: how many species, each new genus and where it went), genera no longer in the list still holding custom
   * species (`genusGone`), custom genera folded into a new official one (`foldedIn`), custom genera kept apart from an
   * official one of the same name in another family (`genusClash`), and subspecies whose species was renamed or moved
   * (`subspeciesToRename`, with Rename… pre-filled with the name suggested). Each list is left out when empty or missing.
   */
  let { result, matches = [], onDecide = () => {} } = $props();

  const uid = $props.id();
  const genusHref = (genus) => `#/explore/${encodeURIComponent(genus.id)}`;
  const speciesHref = (species) => `#/species/${encodeURIComponent(species.id)}`;
</script>

{#snippet speciesItem(species, suggested = null)}
  <li><a href={speciesHref(species)}><i class="bn">{species.name}</i></a>{species.common ? ` (${species.common})` : ''}
    <RenameLink {species} {suggested} /></li>
{/snippet}

{#if result.placed}
  <section class="sec" aria-labelledby="{uid}-placed">
    <h2 id="{uid}-placed">Placed in their families</h2>
    <p class="muted">{result.placed.species === 1 ? '1 species' : `${result.placed.species.toLocaleString()} species`} placed in their families.</p>
    {#if result.placed.newGenera?.length}
      <ul>
        {#each result.placed.newGenera as g (g.genus.id)}
          <li>New genus <a href={genusHref(g.genus)}><i class="bn">{g.genus.name}</i></a> in {g.under.map((c) => c.name).join(' › ')}</li>
        {/each}
      </ul>
    {/if}
  </section>
{/if}
{#if result.genusGone?.length}
  <section class="sec" aria-labelledby="{uid}-gone">
    <h2 id="{uid}-gone">Genera no longer in the list</h2>
    {#each result.genusGone as g (g.genus.id)}
      <p class="muted"><a href={genusHref(g.genus)}><i class="bn">{g.genus.name}</i></a> is no longer in the list. Your custom species stay in it, shown
        and counted, until you rename them:</p>
      <ul class="upd-renames">{#each g.species as s (s.id)}{@render speciesItem(s)}{/each}</ul>
    {/each}
  </section>
{/if}
{#if result.foldedIn?.length}
  <section class="sec" aria-labelledby="{uid}-folded">
    <h2 id="{uid}-folded">Custom genera now in the list</h2>
    {#each result.foldedIn as f (f.genus.id)}
      <p class="muted">Your custom genus <i class="bn">{f.genus.name}</i> is now in the list: its species moved into the official
        <a href={genusHref(f.into)}><i class="bn">{f.into.name}</i></a>.</p>
      <ul>{#each f.species as s (s.id)}<li><a href={speciesHref(s)}><i class="bn">{s.name}</i></a>{s.common ? ` (${s.common})` : ''}</li>{/each}</ul>
    {/each}
  </section>
{/if}
{#if result.genusClash?.length}
  <section class="sec" aria-labelledby="{uid}-clash">
    <h2 id="{uid}-clash">Genera with the same name</h2>
    {#each result.genusClash as c (c.genus.id)}
      <p class="muted">Your custom genus <a href={genusHref(c.genus)}><i class="bn">{c.genus.name}</i></a> stays where it is: the new official
        <a href={genusHref(c.official)}><i class="bn">{c.official.name}</i></a> is in {c.family}.</p>
    {/each}
  </section>
{/if}
{#if result.subspeciesToRename?.length}
  <section class="sec" aria-labelledby="{uid}-subs">
    <h2 id="{uid}-subs">Subspecies to rename</h2>
    <p class="muted">Their species was renamed or moved, so they no longer show under it. Rename them to match:</p>
    <ul class="upd-renames">
      {#each result.subspeciesToRename as r (r.custom.id)}
        <li><a href={speciesHref(r.custom)}><i class="bn">{r.custom.name}</i></a> — its species is now
          <a href={speciesHref(r.species)}><i class="bn">{r.species.name}</i></a>. <RenameLink species={r.custom} suggested={r.suggested} /></li>
      {/each}
    </ul>
  </section>
{/if}

{#if result.notes?.length}
  <ul class="upd-notes" aria-label="Notes">{#each result.notes as note, k (k)}<li>{note}</li>{/each}</ul>
{/if}
{#if result.keptFolders?.length}
  <section class="sec upd-kept" aria-labelledby="{uid}-kept">
    <h2 id="{uid}-kept">Folders kept</h2>
    <p class="muted">These folders still hold other files, so they were left where they are:</p>
    <ul>{#each result.keptFolders as folder (folder)}<li class="mono">{folder}</li>{/each}</ul>
  </section>
{/if}
{#if result.notRemoved?.length}
  <section class="sec upd-kept" aria-labelledby="{uid}-not-removed">
    <h2 id="{uid}-not-removed">Folders that couldn't be removed</h2>
    <p class="muted">These folders were emptied but couldn't be removed. You can delete them yourself:</p>
    <ul>{#each result.notRemoved as folder (folder)}<li class="mono">{folder}</li>{/each}</ul>
  </section>
{/if}
{#if result.leftBehind?.length}
  <section class="sec upd-kept" aria-labelledby="{uid}-left">
    <h2 id="{uid}-left">Photos left behind</h2>
    <p class="muted">{result.leftBehind.length === 1 ? 'This photo' : 'These photos'} couldn't be found in {result.leftBehind.length === 1 ? 'its' : 'their'} old or new folder, so the update went on without {result.leftBehind.length === 1 ? 'it' : 'them'}:</p>
    <ul>{#each result.leftBehind as photo (photo.id)}<li><span class="mono">{photo.fileName}</span> <span class="muted">— was in {photo.oldPath}</span></li>{/each}</ul>
  </section>
{/if}
{#if result.splits?.length}
  <section class="sec" aria-labelledby="{uid}-splits">
    <h2 id="{uid}-splits">Split species</h2>
    <p class="muted">Each of these became several species. Choose which one each photo shows.</p>
    <ul class="upd-splits">
      {#each result.splits as split (split.id)}
        <li>
          <span><i class="bn">{split.name}</i>{split.common ? ` (${split.common})` : ''} · {photoCount(split.photos)} to sort</span>
          <a class="btn ghost" href={splitHref(split.id)} aria-label="Sort photos of {split.name}">Sort photos</a>
        </li>
      {/each}
    </ul>
  </section>
{/if}
{#if matches.length}
  <section class="sec" aria-labelledby="{uid}-matches">
    <h2 id="{uid}-matches">Custom species now in the list</h2>
    {#each matches as match (`${match.custom.id}|${match.official.id}`)}<MatchPrompt {match} onDone={onDecide} />{/each}
  </section>
{/if}
