// Only served by "node site.mjs edit": click a sentence, change it, click elsewhere to save.
const style = document.createElement('style');
style.textContent = `
  [data-edit] { cursor: text; border-radius: 4px; outline: 1px dashed transparent; outline-offset: 4px; }
  [data-edit]:hover { outline-color: currentColor; }
  [data-edit]:focus { outline: 2px solid #2b6fd6; }
  #edit-state { position: fixed; z-index: 9; left: 50%; bottom: 20px; translate: -50%; padding: .5em 1.3em;
    border-radius: 99px; background: #242426; color: #fff; font-size: .9375rem; white-space: nowrap; box-shadow: 0 0 0 1px #fff4; }`;
document.head.append(style);

const state = document.createElement('div');
state.id = 'edit-state';
state.setAttribute('role', 'status');
state.textContent = '点一句话就能改，点别处保存，Esc 放弃';
document.body.append(state);

// Links and buttons are text to edit here, not places to go.
document.addEventListener('click', (event) => {
  if (event.target.closest('a')) event.preventDefault();
});

function show(key, value) {
  for (const element of document.querySelectorAll(`[data-edit="${key}"]`)) element.innerText = value;
}

for (const element of document.querySelectorAll('[data-edit]')) {
  const key = element.dataset.edit;
  let saved = element.innerText;
  element.contentEditable = 'plaintext-only';
  element.addEventListener('keydown', (event) => {
    if (event.key !== 'Escape') return;
    element.innerText = saved;
    element.blur();
  });
  element.addEventListener('blur', async () => {
    const value = element.innerText.trim();
    if (value === saved) return;
    try {
      const response = await fetch('save', { method: 'POST', body: JSON.stringify({ key, value }) });
      if (!response.ok) throw new Error(await response.text());
      saved = value;
      show(key, value);
      state.textContent = '已保存，运行 publish.ps1 后网站才会更新';
    } catch (error) {
      state.textContent = `没保存：${error.message}`;
    }
  });
}
