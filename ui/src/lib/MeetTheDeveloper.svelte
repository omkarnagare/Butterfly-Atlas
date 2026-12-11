<script>
  import { openLink } from './api.js';

  /**
   * Settings → Meet the developer (meet-the-developer design M1–M7): the developer's name, a line about the app and four
   * links. A link is opened by the app in the device's default browser, never in the app window: the page sends only the
   * site's name (POST /api/links/open) and the app opens the address it keeps. When no browser could be opened, the
   * address is shown to copy; a refused or unanswered request says why. One click at a time, so one tab per click.
   * Plain names with our own ↗ mark: no brand symbols, no outside files, nothing fetched.
   */
  const SITES = [
    { site: 'github', label: 'GitHub' },
    { site: 'linkedin', label: 'LinkedIn' },
    { site: 'instagram', label: 'Instagram' },
    { site: 'facebook', label: 'Facebook' },
  ];

  const uid = $props.id();
  let busy = $state(false);
  let address = $state('');
  let problem = $state('');

  async function open(site) {
    if (busy) return;
    busy = true;
    address = '';
    problem = '';
    try {
      const answer = await openLink(site);
      if (!answer.opened) address = answer.address;
    } catch (e) {
      problem = e.message;
    } finally {
      busy = false;
    }
  }
</script>

<section class="sec set" aria-labelledby="{uid}-dev">
  <div class="sec-h"><h2 id="{uid}-dev">Meet the developer</h2></div>
  <div class="dev-about">
    <p class="dev-name">Omkar Nagare</p>
    <p>I built Butterfly Atlas to keep my butterfly photos organised by species, places and tags, so they're easy to browse. I hope it helps you tame your own collection too.</p>
  </div>
  <div class="dev-links">
    {#each SITES as link (link.site)}
      <button class="btn ghost" type="button" aria-disabled={busy} aria-describedby="{uid}-dev-note" onclick={() => open(link.site)}>
        {link.label}
        <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true" focusable="false"><path d="M5 11 11 5M6 5h5v5" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg>
      </button>
    {/each}
  </div>
  <p class="dev-note muted" id="{uid}-dev-note">Links open in your default browser.</p>
  {#if address}
    <p class="problem" role="alert">Your browser couldn't be opened. You can copy the address: <span class="mono dev-address">{address}</span></p>
  {:else if problem}
    <p class="problem" role="alert">{problem}</p>
  {/if}
</section>

<style>
  .dev-about { display: grid; gap: 4px; }
  .dev-about p { margin: 0; }
  .dev-name { font-weight: 650; }
  .dev-links { display: flex; flex-wrap: wrap; gap: 8px; }
  .dev-note { margin: 0; font-size: 13px; }
  .dev-address { user-select: all; overflow-wrap: anywhere; }
</style>
