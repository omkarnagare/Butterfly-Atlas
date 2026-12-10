import { fireEvent, render, screen, within } from '@testing-library/svelte';
import { beforeEach, expect, test, vi } from 'vitest';
import PlaceGeneraDialog from './PlaceGeneraDialog.svelte';
import { ApiError, getChildren } from './api.js';

vi.mock('./api.js', async (original) => ({ ApiError: (await original()).ApiError, getChildren: vi.fn() }));

const card = (id, rank, name) => ({ id, rank, name, common: null, family: name, species: { got: 0, total: 1 } });
const children = {
  'G:butterflies': [card('A1', 'family', 'Nymphalidae'), card('A2', 'family', 'Riodinidae')],
  A1: [card('A40', 'subfamily', 'Limenitidinae')],
  A40: [card('A41', 'tribe', 'Neptini')],
  A2: [],
};
const genera = [
  { genus: 'Athymodes', family: { id: 'A1', name: 'Nymphalidae', common: null }, species: [{ id: 'U3', name: 'Athymodes nana', common: null }] },
  { genus: 'Zemerodes', family: null, species: [{ id: 'U5', name: 'Zemerodes alba', common: null }, { id: 'U6', name: 'Zemerodes nigra', common: 'Black' }] },
];

beforeEach(() => {
  vi.resetAllMocks();
  getChildren.mockImplementation(async (id) => children[id] ?? []);
});

test('asks where each new genus goes (the family only when it is not known), then applies with every place', async () => {
  const onApply = vi.fn().mockResolvedValue(undefined);
  render(PlaceGeneraDialog, { genera, onApply, onClose: vi.fn() });
  const dialog = screen.getByRole('dialog', { name: 'Where the new genera go' });

  const athymodes = within(dialog).getByRole('group', { name: 'Athymodes' });
  expect(athymodes.textContent).toContain('For Athymodes nana');
  expect(within(athymodes).queryByRole('group', { name: 'Family' })).toBeNull();
  expect(athymodes.textContent).toContain('Nymphalidae');
  const zemerodes = within(dialog).getByRole('group', { name: 'Zemerodes' });
  expect(zemerodes.textContent).toContain('For Zemerodes alba, Zemerodes nigra (Black)');
  expect(within(zemerodes).getByRole('group', { name: 'Family' })).toBeTruthy();

  const apply = within(dialog).getByRole('button', { name: 'Apply' });
  expect(apply.getAttribute('aria-disabled')).toBe('true');
  await within(athymodes).findByRole('radio', { name: 'Limenitidinae' });
  await fireEvent.click(apply);
  expect(await within(dialog).findByRole('alert')).toBeTruthy();
  expect(within(dialog).getByRole('alert').textContent).toBe('Choose the subfamily for the new genus Athymodes.');
  expect(onApply).not.toHaveBeenCalled();

  await fireEvent.click(await within(athymodes).findByRole('radio', { name: 'Limenitidinae' }));
  await fireEvent.click(await within(athymodes).findByRole('radio', { name: 'Neptini' }));
  await fireEvent.click(await within(zemerodes).findByRole('radio', { name: 'Riodinidae' }));
  await vi.waitFor(() => expect(apply.getAttribute('aria-disabled')).toBe('false'));
  expect(within(dialog).queryByRole('alert')).toBeNull();
  await fireEvent.click(apply);
  expect(onApply).toHaveBeenCalledWith([
    { genus: 'Athymodes', familyId: 'A1', subfamilyId: 'A40', tribeId: 'A41' },
    { genus: 'Zemerodes', familyId: 'A2', subfamilyId: null, tribeId: null },
  ]);
});

test('a refusal is said in the dialog, which stays; while asked, Apply and Cancel wait', async () => {
  let fail;
  const onApply = vi.fn().mockReturnValue(new Promise((resolve, reject) => { fail = reject; }));
  const onClose = vi.fn();
  render(PlaceGeneraDialog, { genera: [{ ...genera[1], family: { id: 'A2', name: 'Riodinidae', common: null } }], onApply, onClose });
  const dialog = screen.getByRole('dialog', { name: 'Where the new genus goes' });
  const apply = within(dialog).getByRole('button', { name: 'Apply' });
  await vi.waitFor(() => expect(apply.getAttribute('aria-disabled')).toBe('false'));

  await fireEvent.click(apply);
  expect(within(dialog).getByRole('button', { name: 'Applying…' }).getAttribute('aria-disabled')).toBe('true');
  await fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
  expect(onClose).not.toHaveBeenCalled();
  fail(new ApiError('busy', 'Finish the taxonomy update first.', 409));
  expect((await within(dialog).findByRole('alert')).textContent).toBe('Finish the taxonomy update first.');
  expect(within(dialog).getByRole('button', { name: 'Apply' }).getAttribute('aria-disabled')).toBe('false');
  await fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
  expect(onClose).toHaveBeenCalled();
});
