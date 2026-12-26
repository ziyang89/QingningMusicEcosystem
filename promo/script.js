const menuButton = document.querySelector('.menu-button');
const nav = document.querySelector('.nav');

function closeMenu() {
  nav?.classList.remove('open');
  menuButton?.setAttribute('aria-expanded', 'false');
  menuButton?.setAttribute('aria-label', '打开导航');
}

menuButton?.addEventListener('click', () => {
  const open = nav.classList.toggle('open');
  menuButton.setAttribute('aria-expanded', String(open));
  menuButton.setAttribute('aria-label', open ? '关闭导航' : '打开导航');
});
document.querySelectorAll('.nav a').forEach(link => link.addEventListener('click', closeMenu));

const lightbox = document.querySelector('.lightbox');
const lightboxImage = lightbox?.querySelector('img');
const closeButton = lightbox?.querySelector('.lightbox-close');
let previewTrigger = null;

function openPreview(image, trigger) {
  if (!lightbox || !lightboxImage) return;
  previewTrigger = trigger;
  lightboxImage.src = image.src;
  lightboxImage.alt = image.alt;
  lightbox.classList.add('open');
  lightbox.setAttribute('aria-hidden', 'false');
  document.querySelector('main').inert = true;
  document.querySelector('.masthead').inert = true;
  document.querySelector('.footer').inert = true;
  closeButton?.focus();
}

function closePreview() {
  if (!lightbox?.classList.contains('open')) return;
  lightbox.classList.remove('open');
  lightbox.setAttribute('aria-hidden', 'true');
  document.querySelector('main').inert = false;
  document.querySelector('.masthead').inert = false;
  document.querySelector('.footer').inert = false;
  previewTrigger?.focus();
}

lightbox?.setAttribute('aria-hidden', 'true');
document.querySelectorAll('.shot img, .feature img, .device-index img').forEach(image => {
  const trigger = document.createElement('button');
  trigger.type = 'button';
  trigger.className = 'screenshot-preview';
  trigger.setAttribute('aria-label', `放大查看：${image.alt}`);
  image.before(trigger);
  trigger.append(image);
  trigger.addEventListener('click', () => openPreview(image, trigger));
});
lightbox?.addEventListener('click', event => {
  if (event.target === lightbox || event.target.closest('.lightbox-close')) closePreview();
});
document.addEventListener('keydown', event => {
  if (event.key === 'Escape') {
    closePreview();
    closeMenu();
  }
  if (event.key === 'Tab' && lightbox?.classList.contains('open')) {
    event.preventDefault();
    closeButton?.focus();
  }
});

// Progressive enhancement: the complete page stays readable without motion APIs.
const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
const revealGroups = [
  ['.hero-copy > *', 80],
  ['.hero-art, .hero-foot', 80],
  ['.section-top', 0],
  ['.statement > *', 100],
  ['.pain-list > article', 100],
  ['.solution-grid > div', 100],
  ['.steps > li', 70],
  ['.ecosystem-flow', 0],
  ['.proof-row > *', 100],
  ['.feature-grid > article', 100],
  ['.device-index > div', 70],
  ['.cast-feature-grid > *, .cast-capabilities', 90],
  ['.endpoint-line', 0],
  ['.trust-grid > div:first-child', 0],
  ['.trust-facts > div', 70],
  ['.closing > *', 80],
  ['.support > *', 80],
];

if ('IntersectionObserver' in window) {
  const revealObserver = new IntersectionObserver(entries => {
    entries.forEach(entry => {
      if (!entry.isIntersecting) return;
      entry.target.classList.add('is-visible');
      revealObserver.unobserve(entry.target);
    });
  }, { threshold: 0, rootMargin: '0px 0px -36px 0px' });

  revealGroups.forEach(([selector, stagger]) => {
    document.querySelectorAll(selector).forEach((element, index) => {
      element.dataset.reveal = '';
      element.style.setProperty('--reveal-delay', `${Math.min(index, 4) * stagger}ms`);
      revealObserver.observe(element);
    });
  });
  document.documentElement.classList.add('motion-ready');

  // Pause the connector animation when its section leaves the screen.
  const flowObserver = new IntersectionObserver(entries => {
    entries.forEach(entry => entry.target.classList.toggle('is-active', entry.isIntersecting));
  });
  const flow = document.querySelector('.ecosystem-flow');
  if (flow) flowObserver.observe(flow);
}

const progressBar = document.querySelector('.reading-progress span');
const hero = document.querySelector('.hero');
const heroArt = document.querySelector('.hero-art');
const finePointer = window.matchMedia('(min-width: 801px) and (pointer: fine)');
const sectionLinks = [...document.querySelectorAll('.nav a[href^="#"]')];
const navSections = sectionLinks.map(link => ({ link, section: document.querySelector(link.getAttribute('href')) }));
let scrollFrame = 0;

function updateScrollEffects() {
  scrollFrame = 0;
  const scrollRange = document.documentElement.scrollHeight - window.innerHeight;
  const progress = scrollRange > 0 ? Math.min(1, Math.max(0, window.scrollY / scrollRange)) : 0;
  if (progressBar) progressBar.style.transform = `scaleX(${progress})`;

  if (hero && heroArt) {
    const bounds = hero.getBoundingClientRect();
    const amount = !reducedMotion.matches && finePointer.matches
      ? Math.min(Math.max(-bounds.top, 0), bounds.height) : 0;
    heroArt.style.setProperty('--desktop-shift', `${(-amount * 0.035).toFixed(1)}px`);
    heroArt.style.setProperty('--phone-shift', `${(-amount * 0.075).toFixed(1)}px`);
  }

  let current = null;
  navSections.forEach(item => {
    if (item.section?.getBoundingClientRect().top <= window.innerHeight * 0.35) current = item.link;
  });
  sectionLinks.forEach(link => {
    if (link === current) link.setAttribute('aria-current', 'location');
    else link.removeAttribute('aria-current');
  });
}

function requestScrollEffects() {
  if (!scrollFrame) scrollFrame = window.requestAnimationFrame(updateScrollEffects);
}
window.addEventListener('scroll', requestScrollEffects, { passive: true });
window.addEventListener('resize', requestScrollEffects, { passive: true });
window.addEventListener('load', requestScrollEffects, { once: true });
reducedMotion.addEventListener('change', requestScrollEffects);
finePointer.addEventListener('change', requestScrollEffects);
if ('ResizeObserver' in window) new ResizeObserver(requestScrollEffects).observe(document.body);
requestScrollEffects();
