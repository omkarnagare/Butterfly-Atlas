import { fireEvent, render, screen } from '@testing-library/svelte';
import { beforeEach, expect, test, vi } from 'vitest';
import MeetTheDeveloper from './MeetTheDeveloper.svelte';
import { openLink } from './api.js';

vi.mock('./api.js', () => ({ openLink: vi.fn() }));

beforeEach(() => vi.resetAllMocks());

const button = (name) => screen.getByRole('button', { name });

test('the name, the line and the four links, described as opening in the default browser', () => {
  render(MeetTheDeveloper);
  expect(screen.getByRole('heading', { level: 2, name: 'Meet the developer' })).toBeTruthy();
  expect(screen.getByText('Omkar Nagare')).toBeTruthy();
  expect(screen.getByText("I built Butterfly Atlas to keep my butterfly photos organised by species, places and tags, so they're easy to browse. "
    + 'I hope it helps you tame your own collection too.')).toBeTruthy();
  const links = screen.getAllByRole('button');
  expect(links.map((b) => b.textContent.trim())).toEqual(['GitHub', 'LinkedIn', 'Instagram', 'Facebook']);
  for (const link of links) {
    expect(link.getAttribute('aria-describedby')).toBeTruthy();
    expect(document.getElementById(link.getAttribute('aria-describedby')).textContent).toBe('Links open in your default browser.');
    expect(link.querySelector('svg').getAttribute('aria-hidden')).toBe('true');
  }
  expect(screen.queryByRole('alert')).toBeNull();
});

test('a click sends only the site name, and an opened page leaves nothing to say', async () => {
  openLink.mockResolvedValue({ opened: true, address: 'https://github.com/omkarnagare' });
  render(MeetTheDeveloper);
  await fireEvent.click(button('GitHub'));
  await vi.waitFor(() => expect(button('GitHub').getAttribute('aria-disabled')).toBe('false'));
  expect(openLink).toHaveBeenCalledExactlyOnceWith('github');
  expect(screen.queryByRole('alert')).toBeNull();
  for (const [name, site] of [['LinkedIn', 'linkedin'], ['Instagram', 'instagram'], ['Facebook', 'facebook']]) {
    await fireEvent.click(button(name));
    await vi.waitFor(() => expect(openLink).toHaveBeenLastCalledWith(site));
  }
});

test('when the browser could not be opened, the address is shown to copy', async () => {
  openLink.mockResolvedValue({ opened: false, address: 'https://www.facebook.com/omkar.nagare' });
  render(MeetTheDeveloper);
  await fireEvent.click(button('Facebook'));
  const alert = await screen.findByRole('alert');
  expect(alert.textContent).toBe("Your browser couldn't be opened. You can copy the address: https://www.facebook.com/omkar.nagare");
});

test('a refused or unanswered request shows its reason, and the next click clears it', async () => {
  openLink.mockRejectedValueOnce(new Error("Butterfly Atlas isn't answering. Close it and open it again."));
  render(MeetTheDeveloper);
  await fireEvent.click(button('LinkedIn'));
  expect((await screen.findByRole('alert')).textContent).toBe("Butterfly Atlas isn't answering. Close it and open it again.");
  openLink.mockResolvedValue({ opened: true, address: 'https://in.linkedin.com/in/omkar-nagare-aa8ba266' });
  await fireEvent.click(button('LinkedIn'));
  await vi.waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
});

test('a second click while one is on its way sends nothing more', async () => {
  let answer;
  openLink.mockReturnValue(new Promise((resolve) => { answer = resolve; }));
  render(MeetTheDeveloper);
  await fireEvent.click(button('Instagram'));
  expect(button('Instagram').getAttribute('aria-disabled')).toBe('true');
  await fireEvent.click(button('Instagram'));
  await fireEvent.click(button('GitHub'));
  expect(openLink).toHaveBeenCalledOnce();
  answer({ opened: true, address: 'https://www.instagram.com/wearenaturalists/' });
  await vi.waitFor(() => expect(button('Instagram').getAttribute('aria-disabled')).toBe('false'));
});
