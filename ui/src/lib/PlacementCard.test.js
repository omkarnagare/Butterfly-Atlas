import { fireEvent, render, screen, within } from '@testing-library/svelte';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import PlacementCard from './PlacementCard.svelte';
import { ApiError, applyPlacement, getChildren, getPlacement, getStatus, placementLater } from './api.js';
import { resetStatus, status } from './status.svelte.js';

vi.mock('./api.js', async (original) => ({
  ApiError: (await original()).ApiError,
  getPlacement: vi.fn(), applyPlacement: vi.fn(), placementLater: vi.fn(), getStatus: vi.fn(), getChildren: vi.fn(),
}));

beforeEach(() => {
  vi.resetAllMocks();
  resetStatus();
  getStatus.mockImplementation(() => new Promise(() => {}));
  vi.spyOn(Number.prototype, 'toLocaleString').mockImplementation(function () { return new Intl.NumberFormat('en-US').format(this); });
});
afterEach(() => {
  vi.restoreAllMocks();
  for (const main of document.querySelectorAll('main')) main.remove();
});

const pending = (over = {}) => ({ state: 'pending', later: false, species: 5, photos: 40, newGenera: [], ...over });
const athymodes = { genus: 'Athymodes', family: { id: 'A1', name: 'Nymphalidae', common: null }, species: [{ id: 'U3', name: 'Athymodes nana', common: null }] };
const running = { state: 'running', kind: 'place', later: false, progress: { step: 1, steps: 1, stage: 'moves', done: 0, total: 40, continuing: false, waitingFor: null }, notice: null };

function addMain() {
  const main = document.createElement('main');
  main.tabIndex = -1;
  document.body.append(main);
  return main;
}

test('nothing while every custom species is placed, or after Later (on Home)', () => {
  const { container, unmount } = render(PlacementCard);
  expect(container.querySelector('section')).toBeNull();
  unmount();
  status.placement = { pending: true, later: true, species: 5 };
  const second = render(PlacementCard);
  expect(second.container.querySelector('section')).toBeNull();
  expect(getPlacement).not.toHaveBeenCalled();
});

test('pending: the card says how many species and photos move, and how many new genera need a place', async () => {
  status.placement = { pending: true, later: false, species: 5 };
  getPlacement.mockResolvedValue(pending({ newGenera: [athymodes] }));
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('Place your custom species in their families: 5 species, 40 photos. 1 new genus needs a subfamily.'));
  expect(within(card).getByRole('button', { name: 'Apply' })).toBeTruthy();
  expect(within(card).getByRole('button', { name: 'Later' })).toBeTruthy();
});

test('Apply with no new genus starts placing at once; the status follows, and focus goes to the page', async () => {
  status.placement = { pending: true, later: false, species: 2 };
  getPlacement.mockResolvedValue(pending({ species: 2, photos: 1 }));
  applyPlacement.mockResolvedValue(running);
  const main = addMain();
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('2 species, 1 photo.'));
  await fireEvent.click(within(card).getByRole('button', { name: 'Apply' }));
  expect(applyPlacement).toHaveBeenCalledWith([]);
  await vi.waitFor(() => expect(status.taxonomyUpdate).toMatchObject({ state: 'running', kind: 'place', total: 40 }));
  // while it runs the card says so, with a link to the update screen
  const now = screen.getByRole('region', { name: 'Placing your custom species' });
  expect(now.textContent).toContain('Placing your custom species… 0 of 40 photos');
  expect(within(now).getByRole('link', { name: 'See progress' }).getAttribute('href')).toBe('#/update');
  await vi.waitFor(() => expect(document.activeElement).toBe(main));
});

test('Apply with new genera asks where they go first, then applies with them', async () => {
  status.placement = { pending: true, later: false, species: 5 };
  getPlacement.mockResolvedValue(pending({ newGenera: [athymodes] }));
  getChildren.mockImplementation(async (id) => (id === 'A1' ? [] : []));
  applyPlacement.mockResolvedValue(running);
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('1 new genus'));
  await fireEvent.click(within(card).getByRole('button', { name: 'Apply' }));
  const dialog = await screen.findByRole('dialog', { name: 'Where the new genus goes' });
  const apply = within(dialog).getByRole('button', { name: 'Apply' });
  await vi.waitFor(() => expect(apply.getAttribute('aria-disabled')).toBe('false'));
  await fireEvent.click(apply);
  expect(applyPlacement).toHaveBeenCalledWith([{ genus: 'Athymodes', familyId: 'A1', subfamilyId: null, tribeId: null }]);
  await vi.waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
});

test('a refusal (another update running) is said on the card; nothing to place reads the status again', async () => {
  status.placement = { pending: true, later: false, species: 2 };
  getPlacement.mockResolvedValue(pending({ species: 2, photos: 1 }));
  applyPlacement.mockRejectedValueOnce(new ApiError('busy', 'Finish the taxonomy update first.', 409))
    .mockRejectedValueOnce(new ApiError('nothing_to_place', 'Your custom species are already in their families.', 409));
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('2 species'));
  await fireEvent.click(within(card).getByRole('button', { name: 'Apply' }));
  expect((await within(card).findByRole('alert')).textContent).toBe('Finish the taxonomy update first.');
  await fireEvent.click(within(card).getByRole('button', { name: 'Apply' }));
  await vi.waitFor(() => expect(getStatus).toHaveBeenCalled());
});

test('Later hides the card until the app next opens; one that can\'t be saved says why', async () => {
  status.placement = { pending: true, later: false, species: 2 };
  getPlacement.mockResolvedValue(pending({ species: 2, photos: 1 }));
  placementLater.mockRejectedValueOnce(new ApiError('offline', 'Butterfly Atlas could not reach its service.', 0)).mockResolvedValue(null);
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await fireEvent.click(within(card).getByRole('button', { name: 'Later' }));
  expect((await within(card).findByRole('alert')).textContent).toBe('Later couldn’t be saved: Butterfly Atlas could not reach its service.');
  await fireEvent.click(within(card).getByRole('button', { name: 'Later' }));
  await vi.waitFor(() => expect(screen.queryByRole('region', { name: 'Place your custom species' })).toBeNull());
  expect(status.placement.later).toBe(true);
});

test('on the update screen (`always`) the card shows after Later too; details that can\'t be read say so, with Try again', async () => {
  status.placement = { pending: true, later: true, species: 2 };
  getPlacement.mockRejectedValueOnce(new ApiError('offline', 'Butterfly Atlas could not reach its service.', 0)).mockResolvedValue(pending({ species: 2, photos: 3 }));
  render(PlacementCard, { always: true });
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('the details couldn’t be loaded'));
  expect(within(card).getByRole('button', { name: 'Apply' }).getAttribute('aria-disabled')).toBe('true');
  await fireEvent.click(within(card).getByRole('button', { name: 'Try again' }));
  await vi.waitFor(() => expect(card.textContent).toContain('2 species, 3 photos.'));
  expect(within(card).getByRole('button', { name: 'Apply' }).getAttribute('aria-disabled')).toBe('false');
});

test('custom species added after the card appeared: the card reads the placement again when the status\'s count changes', async () => {
  status.placement = { pending: true, later: false, species: 2 };
  getPlacement.mockResolvedValueOnce(pending({ species: 2, photos: 1 })).mockResolvedValue(pending({ species: 3, photos: 1, newGenera: [athymodes] }));
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('2 species, 1 photo.'));
  status.placement = { pending: true, later: false, species: 3 };
  await vi.waitFor(() => expect(card.textContent).toContain('3 species, 1 photo. 1 new genus needs a subfamily.'));
  expect(getPlacement).toHaveBeenCalledTimes(2);
});

test('Apply refused for a new genus it did not know of (place_needed, bad_place): the placement is read again and the new genera asked', async () => {
  status.placement = { pending: true, later: false, species: 2 };
  getPlacement.mockResolvedValueOnce(pending({ species: 2, photos: 1 })).mockResolvedValue(pending({ species: 3, photos: 1, newGenera: [athymodes] }));
  getChildren.mockResolvedValue([]);
  applyPlacement.mockRejectedValueOnce(new ApiError('place_needed', 'Choose the subfamily for the new genus Athymodes.', 400)).mockResolvedValue(running);
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('2 species'));
  await fireEvent.click(within(card).getByRole('button', { name: 'Apply' }));
  expect(applyPlacement).toHaveBeenCalledWith([]);
  const dialog = await screen.findByRole('dialog', { name: 'Where the new genus goes' });
  expect(within(dialog).getByRole('group', { name: 'Athymodes' })).toBeTruthy();
  expect(getPlacement).toHaveBeenCalledTimes(2);
  const apply = within(dialog).getByRole('button', { name: 'Apply' });
  await vi.waitFor(() => expect(apply.getAttribute('aria-disabled')).toBe('false'));
  await fireEvent.click(apply);
  expect(applyPlacement).toHaveBeenLastCalledWith([{ genus: 'Athymodes', familyId: 'A1', subfamilyId: null, tribeId: null }]);
});

test('refused inside the new-genera dialog for a place it did not know of: the list there is read again too', async () => {
  const zemerodes = { genus: 'Zemerodes', family: { id: 'A2', name: 'Riodinidae', common: null }, species: [{ id: 'U5', name: 'Zemerodes alba', common: null }] };
  status.placement = { pending: true, later: false, species: 2 };
  getPlacement.mockResolvedValueOnce(pending({ newGenera: [athymodes] })).mockResolvedValue(pending({ newGenera: [athymodes, zemerodes] }));
  getChildren.mockResolvedValue([]);
  applyPlacement.mockRejectedValueOnce(new ApiError('place_needed', 'Choose the subfamily for the new genus Zemerodes.', 400));
  render(PlacementCard);
  const card = screen.getByRole('region', { name: 'Place your custom species' });
  await vi.waitFor(() => expect(card.textContent).toContain('1 new genus'));
  await fireEvent.click(within(card).getByRole('button', { name: 'Apply' }));
  const dialog = await screen.findByRole('dialog', { name: 'Where the new genus goes' });
  const apply = within(dialog).getByRole('button', { name: 'Apply' });
  await vi.waitFor(() => expect(apply.getAttribute('aria-disabled')).toBe('false'));
  await fireEvent.click(apply);
  expect((await within(dialog).findByRole('alert')).textContent).toBe('Choose the subfamily for the new genus Zemerodes.');
  await vi.waitFor(() => expect(screen.getByRole('dialog', { name: 'Where the new genera go' })).toBeTruthy());
  expect(within(screen.getByRole('dialog')).getByRole('group', { name: 'Zemerodes' })).toBeTruthy();
});
