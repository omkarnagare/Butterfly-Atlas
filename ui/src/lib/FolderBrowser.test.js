import { fireEvent, render, screen, within } from '@testing-library/svelte';
import { beforeEach, expect, test, vi } from 'vitest';
import FolderBrowser from './FolderBrowser.svelte';
import { getFsRoots, inspectChange, inspectFolder, listFolder } from './api.js';

vi.mock('./api.js', () => ({ getFsRoots: vi.fn(), listFolder: vi.fn(), inspectFolder: vi.fn(), inspectChange: vi.fn() }));

beforeEach(() => {
  vi.resetAllMocks();
  vi.spyOn(Number.prototype, 'toLocaleString').mockImplementation(function () { return new Intl.NumberFormat('en-US').format(this); });
});

const roots = [
  { name: 'Home', path: '/Users/you', kind: 'home' },
  { name: 'Pictures', path: '/Users/you/Pictures', kind: 'pictures' },
  { name: 'Photos SSD', path: '/Volumes/Photos SSD', kind: 'drive' },
];
const folder = (path, extra = {}) => {
  const names = path.split('/').filter(Boolean);
  const crumbs = names.slice(1).map((name, k) => ({ name, path: `/${names.slice(0, k + 2).join('/')}` }));
  return {
    path, name: names.at(-1), parent: `/${names.slice(0, -1).join('/')}`, crumbs, folders: [], photos: 0,
    isLibrary: false, openImport: null, ...extra,
  };
};
const pictures = folder('/Users/you/Pictures', {
  folders: [
    { name: 'Butterflies 2024', path: '/Users/you/Pictures/Butterflies 2024', folders: 12, photos: 1412 },
    { name: 'Empty', path: '/Users/you/Pictures/Empty', folders: 0, photos: 0 },
    { name: 'Uncounted', path: '/Users/you/Pictures/Uncounted', folders: null, photos: null },
  ],
  photos: 3,
});
const butterflies = folder('/Users/you/Pictures/Butterflies 2024', {
  folders: [{ name: 'Sinhagad, Aug 2024', path: '/Users/you/Pictures/Butterflies 2024/Sinhagad, Aug 2024', folders: 0, photos: 1 }],
  photos: 38,
});

function setUp(...answers) {
  getFsRoots.mockResolvedValue(roots);
  const byPath = new Map([pictures, butterflies, ...answers].map((f) => [f.path, f]));
  listFolder.mockImplementation(async (path) => {
    if (byPath.has(path)) return byPath.get(path);
    throw Object.assign(new Error("That folder can't be found."), { code: 'folder_not_found' });
  });
}

test('opens at Pictures with shortcuts, the path and the folders inside with their counts', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });

  const dialog = screen.getByRole('dialog', { name: 'Choose a folder to import' });
  expect(dialog.contains(document.activeElement)).toBe(true);
  const list = await screen.findByRole('list', { name: 'Folders in Pictures' });
  expect(listFolder).toHaveBeenCalledWith('/Users/you/Pictures', expect.anything());
  expect(within(screen.getByRole('navigation', { name: 'Places' })).getAllByRole('button').map((b) => b.textContent.trim()))
    .toEqual(['Home', 'Pictures', 'Photos SSD']);
  expect(screen.getByRole('button', { name: 'Pictures' }).getAttribute('aria-current')).toBe('true');
  expect(screen.getByRole('button', { name: 'Home' }).getAttribute('aria-current')).toBeNull();
  const rows = within(list).getAllByRole('button').map((b) => b.textContent.replace(/\s+/g, ' ').trim());
  expect(rows).toEqual(['Butterflies 2024 12 folders · 1,412 photos', 'Empty Empty', 'Uncounted']);
  expect(screen.getByText('3 photos in this folder, more in the folders inside.')).toBeTruthy();
});

test('a cloud folder shortcut shows a cloud and opens where the sync app keeps it', async () => {
  const myDrive = folder('/Users/you/Library/CloudStorage/GoogleDrive-you/My Drive');
  setUp(myDrive);
  getFsRoots.mockResolvedValue([
    ...roots.slice(0, 2), { name: 'Google Drive', path: myDrive.path, kind: 'cloud' }, roots[2],
  ]);
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Pictures' });

  const shortcut = screen.getByRole('button', { name: 'Google Drive' });
  expect(shortcut.querySelector('svg').dataset.kind).toBe('cloud');
  await fireEvent.click(shortcut);

  await vi.waitFor(() => expect(listFolder).toHaveBeenCalledWith(myDrive.path, expect.anything()));
  await vi.waitFor(() => expect(shortcut.getAttribute('aria-current')).toBe('true'));
});

test('opening a folder lists it and moves focus to its first folder; the path goes back up', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });

  await fireEvent.click(await screen.findByRole('button', { name: /^Butterflies 2024/ }));
  const list = await screen.findByRole('list', { name: 'Folders in Butterflies 2024' });
  await vi.waitFor(() => expect(document.activeElement).toBe(within(list).getAllByRole('button')[0]));
  const places = screen.getByRole('navigation', { name: 'Places' });
  expect(within(places).getByRole('button', { name: 'Pictures' }).getAttribute('aria-current')).toBe('true');
  const path = screen.getByRole('navigation', { name: 'Folder path' });
  expect(within(path).getByText('Butterflies 2024').getAttribute('aria-current')).toBe('page');

  await fireEvent.click(within(path).getByRole('button', { name: 'Pictures' }));
  expect(await screen.findByRole('list', { name: 'Folders in Pictures' })).toBeTruthy();
});

test('a pasted path opens that folder; one that cannot be found says so and keeps the folder shown', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  const field = screen.getByRole('textbox', { name: 'Or paste the path of a folder' });

  await fireEvent.input(field, { target: { value: '/nowhere' } });
  await fireEvent.submit(field.closest('form'));
  expect((await screen.findByRole('alert')).textContent).toBe("That folder can't be found.");
  expect(screen.getByRole('list', { name: 'Folders in Pictures' })).toBeTruthy();

  await fireEvent.input(field, { target: { value: '  /Users/you/Pictures/Butterflies 2024 ' } });
  await fireEvent.submit(field.closest('form'));
  expect(await screen.findByRole('list', { name: 'Folders in Butterflies 2024' })).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
  expect(field.value).toBe('');
});

test('chooses the folder shown, and shows why when that fails', async () => {
  setUp();
  const onChoose = vi.fn().mockRejectedValueOnce(new Error('Butterfly Atlas can\'t open that folder.')).mockResolvedValue(undefined);
  render(FolderBrowser, { startPath: '/Users/you/Pictures/Butterflies 2024', onChoose, onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Butterflies 2024' });

  const button = screen.getByRole('button', { name: 'Import this folder' });
  expect(button.getAttribute('aria-describedby')).toBe(screen.getByText('38 photos in this folder, more in the folders inside.').id);
  await fireEvent.click(button);
  expect(onChoose).toHaveBeenCalledWith(expect.objectContaining({ path: '/Users/you/Pictures/Butterflies 2024' }));
  expect((await screen.findByRole('alert')).textContent).toBe("Butterfly Atlas can't open that folder.");

  await fireEvent.click(button);
  expect(onChoose).toHaveBeenCalledTimes(2);
  await vi.waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
});

test('the library folder cannot be chosen, and says why', async () => {
  setUp(folder('/Users/you/Pictures/Atlas', { isLibrary: true }));
  const onChoose = vi.fn();
  render(FolderBrowser, { startPath: '/Users/you/Pictures/Atlas', onChoose, onClose: vi.fn() });

  const reason = await screen.findByText("That's your library folder. Choose the folder your photos are in.");
  const button = screen.getByRole('button', { name: 'Import this folder' });
  expect(button.getAttribute('aria-disabled')).toBe('true');
  expect(button.getAttribute('aria-describedby')).toBe(reason.id);
  await fireEvent.click(button);
  expect(onChoose).not.toHaveBeenCalled();
});

test('a folder with an unfinished import offers to continue it; relocating reads Use this folder', async () => {
  setUp(folder('/Users/you/Pictures/Old', { photos: 9, openImport: { id: 3, filed: 3412, total: 9870 } }));
  const { unmount } = render(FolderBrowser, { startPath: '/Users/you/Pictures/Old', onChoose: vi.fn(), onClose: vi.fn() });

  expect(await screen.findByRole('button', { name: 'Continue your import' })).toBeTruthy();
  expect(screen.getByText("You've filed 3,412 of 9,870 photos from this folder.")).toBeTruthy();
  unmount();

  render(FolderBrowser, { title: 'Where is Old now?', relocating: true, startPath: '/Users/you/Pictures/Old', onChoose: vi.fn(), onClose: vi.fn() });
  expect(await screen.findByRole('button', { name: 'Use this folder' })).toBeTruthy();
  expect(screen.getByRole('dialog', { name: 'Where is Old now?' })).toBeTruthy();
});

test('Escape and Cancel close it, and focus goes back to where it was', async () => {
  setUp();
  const opener = document.createElement('button');
  document.body.append(opener);
  opener.focus();
  const onClose = vi.fn();
  const { unmount } = render(FolderBrowser, { onChoose: vi.fn(), onClose });
  await screen.findByRole('list', { name: 'Folders in Pictures' });

  await fireEvent.keyDown(window, { key: 'Escape' });
  await fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
  expect(onClose).toHaveBeenCalledTimes(2);
  unmount();
  await Promise.resolve();
  expect(document.activeElement).toBe(opener);
  opener.remove();
});

test('says why when the shortcuts cannot be listed', async () => {
  getFsRoots.mockRejectedValue(new Error('Butterfly Atlas could not reach its service. Close the app and open it again.'));
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });

  expect((await screen.findByRole('alert')).textContent).toContain('could not reach its service');
  expect(screen.getByRole('button', { name: 'Import this folder' }).getAttribute('aria-disabled')).toBe('true');
});

test('the server\'s refusal of the library folder shows beside the button', async () => {
  setUp();
  const refusal = "That's your library folder. Choose the folder your photos are in.";
  const onChoose = vi.fn().mockRejectedValue(Object.assign(new Error(refusal), { code: 'library_folder' }));
  render(FolderBrowser, { onChoose, onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Pictures' });

  const button = screen.getByRole('button', { name: 'Import this folder' });
  await fireEvent.click(button);
  const alert = await screen.findByRole('alert');
  expect(alert.textContent).toBe(refusal);
  expect(alert.parentElement).toBe(button.parentElement);
  expect(button.getAttribute('aria-describedby')).toBe(alert.id);
});

test('Enter in the path field opens the folder', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  const field = screen.getByRole('textbox', { name: 'Or paste the path of a folder' });

  await fireEvent.input(field, { target: { value: '/Users/you/Pictures/Butterflies 2024' } });
  await fireEvent.keyDown(field, { key: 'Enter' });
  expect(await screen.findByRole('list', { name: 'Folders in Butterflies 2024' })).toBeTruthy();
});

test('the folder list is one Tab stop: arrows, Home and End move in it, Enter opens, Backspace and Alt+Up go up a level', async () => {
  setUp(folder('/Users/you', { folders: [{ name: 'Pictures', path: '/Users/you/Pictures', folders: 3, photos: 3 }] }));
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  const list = await screen.findByRole('list', { name: 'Folders in Pictures' });
  const buttons = within(list).getAllByRole('button');
  expect(buttons.map((b) => b.getAttribute('tabindex'))).toEqual(['0', '-1', '-1']);

  buttons[0].focus();
  await fireEvent.keyDown(buttons[0], { key: 'ArrowDown' });
  expect(document.activeElement).toBe(buttons[1]);
  expect(buttons.map((b) => b.getAttribute('tabindex'))).toEqual(['-1', '0', '-1']);
  await fireEvent.keyDown(buttons[1], { key: 'End' });
  expect(document.activeElement).toBe(buttons[2]);
  await fireEvent.keyDown(buttons[2], { key: 'ArrowDown' });
  expect(document.activeElement).toBe(buttons[2]);
  await fireEvent.keyDown(buttons[2], { key: 'Home' });
  expect(document.activeElement).toBe(buttons[0]);
  await fireEvent.keyDown(buttons[0], { key: 'ArrowUp' });
  expect(document.activeElement).toBe(buttons[0]);

  await fireEvent.keyDown(buttons[0], { key: 'Backspace' });
  expect(await screen.findByRole('list', { name: 'Folders in you' })).toBeTruthy();
  expect(listFolder).toHaveBeenLastCalledWith('/Users/you', expect.anything());

  await fireEvent.click(screen.getByRole('button', { name: /^Pictures 3 folders/ }));
  const back = await screen.findByRole('list', { name: 'Folders in Pictures' });
  await fireEvent.keyDown(within(back).getAllByRole('button')[0], { key: 'ArrowUp', altKey: true });
  expect(await screen.findByRole('list', { name: 'Folders in you' })).toBeTruthy();
});

test('Backspace in the path field edits the path, it does not go up', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  const field = screen.getByRole('textbox', { name: 'Or paste the path of a folder' });
  await fireEvent.keyDown(field, { key: 'Backspace' });
  expect(listFolder).toHaveBeenCalledTimes(1);
});

test('only the folder list is busy while a folder opens, and closing is ignored while a choice is being made', async () => {
  setUp();
  let answer;
  const onChoose = vi.fn(() => new Promise((resolve) => { answer = resolve; }));
  const onClose = vi.fn();
  render(FolderBrowser, { onChoose, onClose });
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  const dialog = screen.getByRole('dialog');
  expect(dialog.hasAttribute('aria-busy')).toBe(false);
  expect(document.querySelector('.fb-main').getAttribute('aria-busy')).toBe('false');

  await fireEvent.click(screen.getByRole('button', { name: 'Import this folder' }));
  await fireEvent.keyDown(window, { key: 'Escape' });
  await fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
  await fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  expect(onClose).not.toHaveBeenCalled();
  answer();
  await vi.waitFor(() => expect(screen.getByRole('button', { name: 'Import this folder' })).toBeTruthy());
  await fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
  expect(onClose).toHaveBeenCalledOnce();
});

test('focus goes back to the place it names when it closes', async () => {
  setUp();
  const target = document.createElement('button');
  document.body.append(target);
  const { unmount } = render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn(), returnFocus: () => target });
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  unmount();
  await Promise.resolve();
  expect(document.activeElement).toBe(target);
  target.remove();
});

/* ---------- small fixes (polish) ---------- */

test('a newer listing wins over an older one that answers late, and the older one is aborted', async () => {
  getFsRoots.mockResolvedValue(roots);
  const answers = new Map();
  const signals = new Map();
  listFolder.mockImplementation((path, { signal } = {}) => new Promise((resolve) => { answers.set(path, resolve); signals.set(path, signal); }));
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  await vi.waitFor(() => expect(answers.has('/Users/you/Pictures')).toBe(true));
  answers.get('/Users/you/Pictures')(pictures);
  await screen.findByRole('list', { name: 'Folders in Pictures' });

  await fireEvent.click(screen.getByRole('button', { name: 'Home' }));
  await fireEvent.click(screen.getByRole('button', { name: 'Photos SSD' }));
  expect(signals.get('/Users/you').aborted).toBe(true);
  expect(signals.get('/Volumes/Photos SSD').aborted).toBe(false);
  answers.get('/Volumes/Photos SSD')(folder('/Volumes/Photos SSD', { folders: [{ name: 'DCIM', path: '/Volumes/Photos SSD/DCIM', folders: 0, photos: 4 }] }));
  answers.get('/Users/you')(folder('/Users/you', { folders: [{ name: 'Pictures', path: '/Users/you/Pictures', folders: 3, photos: 3 }] }));
  expect(await screen.findByRole('list', { name: 'Folders in Photos SSD' })).toBeTruthy();
  await Promise.resolve();
  expect(screen.queryByRole('list', { name: 'Folders in you' })).toBeNull();
});

test('a typed path is kept when another folder is opened, and cleared once it is opened itself', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  const field = screen.getByRole('textbox', { name: 'Or paste the path of a folder' });
  await fireEvent.input(field, { target: { value: '/Users/you/Pictures/Butterflies 2024' } });

  await fireEvent.click(screen.getByRole('button', { name: /^Butterflies 2024 12 folders/ }));
  await screen.findByRole('list', { name: 'Folders in Butterflies 2024' });
  expect(field.value).toBe('/Users/you/Pictures/Butterflies 2024');
  await fireEvent.click(within(screen.getByRole('navigation', { name: 'Folder path' })).getByRole('button', { name: 'Pictures' }));
  await screen.findByRole('list', { name: 'Folders in Pictures' });
  await fireEvent.keyDown(field, { key: 'Enter' });
  await screen.findByRole('list', { name: 'Folders in Butterflies 2024' });
  expect(field.value).toBe('');
});

test('long and right-to-left names keep their full name and their own direction', async () => {
  const long = 'מסע פרפרים בגליל העליון, אוגוסט 2024 — כל התמונות';
  setUp(folder('/Users/you/Pictures', { folders: [{ name: long, path: `/Users/you/Pictures/${long}`, folders: 0, photos: 2 }], photos: 0 }));
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  const list = await screen.findByRole('list', { name: 'Folders in Pictures' });
  const name = list.querySelector('.nm');
  expect(name.getAttribute('title')).toBe(long);
  expect(name.getAttribute('dir')).toBe('auto');
  expect(screen.getByRole('navigation', { name: 'Folder path' }).querySelector('[aria-current]').getAttribute('dir')).toBe('auto');
});

test('the path field\'s example looks like a path on this computer', async () => {
  getFsRoots.mockResolvedValue([{ name: 'C:', path: 'C:\\', kind: 'drive' }]);
  listFolder.mockRejectedValue(new Error("That folder can't be found."));
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  const field = screen.getByRole('textbox', { name: 'Or paste the path of a folder' });
  await vi.waitFor(() => expect(field.getAttribute('placeholder')).toBe('For example, C:\\Users\\you\\Pictures\\Butterflies'));
});

test('with no folder shown it suggests pasting a path', async () => {
  getFsRoots.mockResolvedValue([]);
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  expect(await screen.findByText('Paste the path of a folder below to open it.')).toBeTruthy();
});

test('"more in the folders inside" only when a folder inside has photos', async () => {
  setUp(folder('/Users/you/Pictures', { folders: [{ name: 'Empty', path: '/Users/you/Pictures/Empty', folders: 0, photos: 0 }], photos: 3 }));
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  expect(await screen.findByText('3 photos in this folder.')).toBeTruthy();
});

test('for an export it is titled "Choose where to export", chooses with "Export here" and says nothing of imports or photo counts', async () => {
  setUp(folder('/Users/you/Pictures/Old', { photos: 9, openImport: { id: 3, filed: 3412, total: 9870 } }));
  const onChoose = vi.fn();
  render(FolderBrowser, { exporting: true, startPath: '/Users/you/Pictures/Old', onChoose, onClose: vi.fn() });

  expect(screen.getByRole('dialog', { name: 'Choose where to export' })).toBeTruthy();
  const here = await screen.findByText('The export goes inside Old.');
  const button = screen.getByRole('button', { name: 'Export here' });
  expect(button.getAttribute('aria-describedby')).toBe(here.id);
  expect(screen.queryByText(/filed|import/i)).toBeNull();
  expect(screen.queryByText(/in this folder/)).toBeNull();
  await fireEvent.click(button);
  expect(onChoose).toHaveBeenCalledWith(expect.objectContaining({ path: '/Users/you/Pictures/Old' }));
});

test('for an export the library folder cannot be chosen either, and says to choose one outside it', async () => {
  setUp(folder('/Users/you/Pictures/Atlas', { isLibrary: true }));
  const onChoose = vi.fn();
  render(FolderBrowser, { exporting: true, startPath: '/Users/you/Pictures/Atlas', onChoose, onClose: vi.fn() });

  const reason = await screen.findByText("That's your library folder. Choose a folder outside the library.");
  const button = screen.getByRole('button', { name: 'Export here' });
  expect(button.getAttribute('aria-disabled')).toBe('true');
  expect(button.getAttribute('aria-describedby')).toBe(reason.id);
  await fireEvent.click(button);
  button.focus();
  await fireEvent.keyDown(button, { key: 'Enter' });
  expect(onChoose).not.toHaveBeenCalled();
});

test('for an export a folder with no name of its own (the top of a drive) is named by its path, as the server names it', async () => {
  const top = { path: '/', name: '/', parent: null, crumbs: [{ name: '/', path: '/' }], folders: [], photos: 0, isLibrary: false, openImport: null };
  setUp(top);
  render(FolderBrowser, { exporting: true, startPath: '/', onChoose: vi.fn(), onClose: vi.fn() });
  expect(await screen.findByText('The export goes inside /.')).toBeTruthy();
});

test('for a backup it is titled "Choose where to back up", chooses with "Back up here", and the library folder cannot be chosen', async () => {
  setUp(folder('/Volumes/Backup', { photos: 9, openImport: { id: 3, filed: 3412, total: 9870 } }));
  const onChoose = vi.fn();
  const { unmount } = render(FolderBrowser, { backup: true, startPath: '/Volumes/Backup', onChoose, onClose: vi.fn() });

  expect(screen.getByRole('dialog', { name: 'Choose where to back up' })).toBeTruthy();
  const here = await screen.findByText('The backup goes inside Backup.');
  const button = screen.getByRole('button', { name: 'Back up here' });
  expect(button.getAttribute('aria-describedby')).toBe(here.id);
  expect(screen.queryByText(/filed|import/i)).toBeNull();
  await fireEvent.click(button);
  expect(onChoose).toHaveBeenCalledWith(expect.objectContaining({ path: '/Volumes/Backup' }));
  unmount();

  setUp(folder('/Users/you/Pictures/Atlas', { isLibrary: true }));
  render(FolderBrowser, { backup: true, startPath: '/Users/you/Pictures/Atlas', onChoose, onClose: vi.fn() });
  expect(await screen.findByText("That's your library folder. Choose a folder outside the library.")).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Back up here' }).getAttribute('aria-disabled')).toBe('true');
});

// ---- setup (choosing where to keep the library) ----

const documents = folder('/Users/you/Documents', {
  folders: [{ name: 'Old', path: '/Users/you/Documents/Old', folders: 1, photos: 240 }],
  photos: 12,
});
const inspected = (path, kind, extra = {}) => ({ path, absolute: true, libraryFolder: `${path}/Butterfly_Atlas`, kind, unfinished: null, ...extra });

function setUpForSetup(checks) {
  getFsRoots.mockResolvedValue([...roots, { name: 'Documents', path: '/Users/you/Documents', kind: 'documents' }]);
  const byPath = new Map([pictures, documents, folder('/Users/you/Documents/Old')].map((f) => [f.path, f]));
  listFolder.mockImplementation(async (path) => byPath.get(path));
  inspectFolder.mockImplementation(async (path) => checks[path]);
}

test('for setup it is titled "Choose where to keep your library", opens at Documents, and says the library is made inside', async () => {
  setUpForSetup({ '/Users/you/Documents': inspected('/Users/you/Documents', 'create') });
  const onChoose = vi.fn();
  render(FolderBrowser, { setup: true, onChoose, onClose: vi.fn() });

  expect(screen.getByRole('dialog', { name: 'Choose where to keep your library' })).toBeTruthy();
  const here = await screen.findByText('Your library will be created in /Users/you/Documents/Butterfly_Atlas.');
  expect(inspectFolder).toHaveBeenCalledWith('/Users/you/Documents', false);
  const rows = within(screen.getByRole('list', { name: 'Folders in Documents' })).getAllByRole('button')
    .map((b) => b.textContent.replace(/\s+/g, ' ').trim());
  expect(rows).toEqual(['Old 1 folder']);
  expect(screen.queryByText(/photos/)).toBeNull();
  const button = screen.getByRole('button', { name: 'Use this folder' });
  expect(button.getAttribute('aria-describedby')).toBe(here.id);
  await fireEvent.click(button);
  expect(onChoose).toHaveBeenCalledWith(expect.objectContaining({ path: '/Users/you/Documents' }));
});

test('for setup a folder with a library opens it, saying what unfinished work will be cleared', async () => {
  setUpForSetup({
    '/Users/you/Documents': inspected('/Users/you/Documents', 'create'),
    '/Users/you/Documents/Old': inspected('/Users/you/Documents/Old', 'existing', {
      libraryFolder: '/Users/you/Documents/Old', unfinished: { imports: 1, exports: 1, backups: 0 },
    }),
  });
  render(FolderBrowser, { setup: true, onChoose: vi.fn(), onClose: vi.fn() });

  await fireEvent.click(await screen.findByRole('button', { name: /^Old/ }));

  expect(await screen.findByText(/^This folder already has a Butterfly Atlas library\. It will open as it is, except for work left unfinished where it was used before: 1 import and 1 paused export\./))
    .toBeTruthy();
  expect(screen.getByRole('button', { name: 'Open this existing library' }).getAttribute('aria-disabled')).toBe('false');
});

test('for setup a folder that cannot hold the library cannot be chosen, and says why', async () => {
  setUpForSetup({ '/Users/you/Documents': inspected('/Users/you/Documents', 'taken') });
  const onChoose = vi.fn();
  render(FolderBrowser, { setup: true, onChoose, onClose: vi.fn() });

  await screen.findByText("/Users/you/Documents/Butterfly_Atlas already exists and isn't a Butterfly Atlas library. Choose another folder.");
  const button = screen.getByRole('button', { name: 'Use this folder' });
  expect(button.getAttribute('aria-disabled')).toBe('true');
  await fireEvent.click(button);
  expect(onChoose).not.toHaveBeenCalled();
});

test('for setup a folder whose check fails says why and cannot be chosen', async () => {
  setUpForSetup({});
  inspectFolder.mockRejectedValue(new Error('Butterfly Atlas is not responding.'));
  render(FolderBrowser, { setup: true, onChoose: vi.fn(), onClose: vi.fn() });

  expect((await screen.findByRole('alert')).textContent).toBe('Butterfly Atlas is not responding.');
  expect(screen.getByRole('button', { name: 'Use this folder' }).getAttribute('aria-disabled')).toBe('true');
});

// ---- changing the library folder from Settings (change-library-folder design §3) ----

const GB = 1024 ** 3;

function setUpForChange(checks) {
  setUpForSetup({});
  inspectChange.mockImplementation(async (path) => checks[path]);
}

test('Move library: titled for the move, opens at Documents, checks the folder for a move, and says where and how big', async () => {
  setUpForChange({ '/Users/you/Documents': inspected('/Users/you/Documents', 'create', { refusal: null, free: 80.1 * GB, needed: 13.2 * GB }) });
  const onChoose = vi.fn();
  render(FolderBrowser, { change: 'move', librarySize: 12.4 * GB, onChoose, onClose: vi.fn() });

  expect(screen.getByRole('dialog', { name: 'Choose where to move your library' })).toBeTruthy();
  const here = await screen.findByText('Your library will be moved to /Users/you/Documents/Butterfly_Atlas. It is 12.4 GB; that drive has 80.1 GB free.');
  expect(inspectChange).toHaveBeenCalledWith('/Users/you/Documents', 'move');
  expect(inspectFolder).not.toHaveBeenCalled();
  // no photo counts, as for setup
  expect(screen.queryByText(/photos/)).toBeNull();
  const button = screen.getByRole('button', { name: 'Move here' });
  expect(button.getAttribute('aria-describedby')).toBe(here.id);
  await fireEvent.click(button);
  expect(onChoose).toHaveBeenCalledWith(expect.objectContaining({ path: '/Users/you/Documents' }));
});

test('Move library: a refused folder says why and Move here does nothing', async () => {
  setUpForChange({ '/Users/you/Documents': inspected('/Users/you/Documents', 'create', { refusal: 'not_enough_space', free: 3.2 * GB, needed: 13.2 * GB }) });
  const onChoose = vi.fn();
  render(FolderBrowser, { change: 'move', librarySize: 12.4 * GB, onChoose, onClose: vi.fn() });

  await screen.findByText('That drive has 3.2 GB free; moving your library needs about 13.2 GB.');
  const button = screen.getByRole('button', { name: 'Move here' });
  expect(button.getAttribute('aria-disabled')).toBe('true');
  await fireEvent.click(button);
  expect(onChoose).not.toHaveBeenCalled();
});

test('Move library from a cloud folder: the size is counted when the move starts', async () => {
  setUpForChange({ '/Users/you/Documents': inspected('/Users/you/Documents', 'create', { refusal: null, free: 80.1 * GB, needed: null, cloud: null }) });
  render(FolderBrowser, { change: 'move', librarySize: null, onChoose: vi.fn(), onClose: vi.fn() });

  expect(await screen.findByText('Your library will be moved to /Users/you/Documents/Butterfly_Atlas. Its size is counted when the move starts;'
    + ' that drive has 80.1 GB free.')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Move here' }).getAttribute('aria-disabled')).not.toBe('true');
});

test('Move library into a cloud folder: its free space is said to be this device\'s', async () => {
  setUpForChange({
    '/Users/you/Documents': inspected('/Users/you/Documents', 'create', { refusal: null, free: 80.1 * GB, needed: 13.2 * GB, cloud: 'OneDrive' }),
  });
  render(FolderBrowser, { change: 'move', librarySize: 12.4 * GB, onChoose: vi.fn(), onClose: vi.fn() });

  expect(await screen.findByText('Your library will be moved to /Users/you/Documents/Butterfly_Atlas. It is 12.4 GB; that folder has 80.1 GB free'
    + ' on this device.')).toBeTruthy();
});

test('Move library into a cloud folder without the room says the free space is this device\'s', async () => {
  setUpForChange({
    '/Users/you/Documents': inspected('/Users/you/Documents', 'create', { refusal: 'not_enough_space', free: 3.2 * GB, needed: 13.2 * GB, cloud: 'OneDrive' }),
  });
  render(FolderBrowser, { change: 'move', librarySize: 12.4 * GB, onChoose: vi.fn(), onClose: vi.fn() });

  expect(await screen.findByText('That folder has 3.2 GB free on this device; moving your library needs about 13.2 GB.')).toBeTruthy();
});

test('Use a different library: setup\'s lines and buttons, and the library in use is refused', async () => {
  setUpForChange({
    '/Users/you/Documents': inspected('/Users/you/Documents', 'existing', { libraryFolder: '/Users/you/Documents', refusal: 'current_library' }),
    '/Users/you/Documents/Old': inspected('/Users/you/Documents/Old', 'existing', {
      libraryFolder: '/Users/you/Documents/Old', refusal: null, unfinished: { imports: 0, exports: 1, backups: 0 },
    }),
  });
  const onChoose = vi.fn();
  render(FolderBrowser, { change: 'switch', onChoose, onClose: vi.fn() });

  expect(screen.getByRole('dialog', { name: 'Choose a library to use' })).toBeTruthy();
  await screen.findByText('That is the library you are using.');
  expect(inspectChange).toHaveBeenCalledWith('/Users/you/Documents', 'switch');
  expect(screen.getByRole('button', { name: 'Open this existing library' }).getAttribute('aria-disabled')).toBe('true');

  await fireEvent.click(await screen.findByRole('button', { name: /^Old/ }));
  expect(await screen.findByText(/^This folder already has a Butterfly Atlas library\. It will open as it is, except for work left unfinished where it was used before: 1 paused export\./))
    .toBeTruthy();
  const open = screen.getByRole('button', { name: 'Open this existing library' });
  expect(open.getAttribute('aria-disabled')).toBe('false');
  await fireEvent.click(open);
  expect(onChoose).toHaveBeenCalledWith(expect.objectContaining({ path: '/Users/you/Documents/Old' }));
});

test('a change the server refuses when it is started says why beside the button, and the browser stays open', async () => {
  setUpForChange({ '/Users/you/Documents': inspected('/Users/you/Documents', 'create', { refusal: null, free: 80 * GB, needed: 13 * GB }) });
  let refuse;
  const onChoose = vi.fn(() => new Promise((_, reject) => { refuse = reject; }));
  const onClose = vi.fn();
  render(FolderBrowser, { change: 'move', librarySize: 12 * GB, onChoose, onClose });

  await screen.findByText(/^Your library will be moved to/);
  await fireEvent.click(screen.getByRole('button', { name: 'Move here' }));
  // while it starts, the button says so and the browser can't be closed
  expect(screen.getByRole('button', { name: 'Starting…' })).toBeTruthy();
  await fireEvent.keyDown(window, { key: 'Escape' });
  expect(onClose).not.toHaveBeenCalled();
  refuse(Object.assign(new Error('An export is running. Pause it or wait for it to finish, then try again.'), { code: 'work_running' }));
  expect((await screen.findByRole('alert')).textContent).toBe('An export is running. Pause it or wait for it to finish, then try again.');
  expect(screen.getByRole('button', { name: 'Move here' })).toBeTruthy();
  expect(screen.getByRole('dialog', { name: 'Choose where to move your library' })).toBeTruthy();
});

test('a folder that is slow to open says so on its row, and the list waits faded until it opens', async () => {
  setUp();
  let answer;
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  const list = await screen.findByRole('list', { name: 'Folders in Pictures' });
  listFolder.mockImplementationOnce(() => new Promise((resolve) => { answer = resolve; }));

  await fireEvent.click(within(list).getByRole('button', { name: /^Butterflies 2024/ }));
  const row = within(list).getByRole('button', { name: /^Butterflies 2024/ });
  expect(row.textContent).toContain('Opening…');
  expect(row.querySelector('.ct').textContent).not.toContain('12 folders');
  expect(list.classList.contains('busy')).toBe(true);
  expect(within(list).getByRole('button', { name: /^Empty/ }).textContent).not.toContain('Opening…');

  answer(butterflies);
  const inside = await screen.findByRole('list', { name: 'Folders in Butterflies 2024' });
  expect(inside.classList.contains('busy')).toBe(false);
  expect(inside.textContent).not.toContain('Opening…');
});

test('a folder that fails to open stops saying it is opening', async () => {
  setUp();
  render(FolderBrowser, { onChoose: vi.fn(), onClose: vi.fn() });
  const list = await screen.findByRole('list', { name: 'Folders in Pictures' });

  await fireEvent.click(within(list).getByRole('button', { name: /^Uncounted/ }));
  expect(await screen.findByRole('alert')).toHaveProperty('textContent', "That folder can't be found.");
  expect(list.textContent).not.toContain('Opening…');
  expect(list.classList.contains('busy')).toBe(false);
});
