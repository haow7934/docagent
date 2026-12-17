/**
 * 按住把手拖动改尺寸，onMove 收到相对按下时的位移 (dx, dy)。
 * 拖动期间整页用同一个光标、不选中文字，不然划过编辑器会选中一片正文。
 */
export function startDrag(event, cursor, onMove) {
  const { clientX, clientY } = event
  const move = (e) => onMove(e.clientX - clientX, e.clientY - clientY)
  const stop = () => {
    window.removeEventListener('pointermove', move)
    window.removeEventListener('pointerup', stop)
    document.body.style.cursor = ''
    document.body.style.userSelect = ''
  }
  window.addEventListener('pointermove', move)
  window.addEventListener('pointerup', stop)
  document.body.style.cursor = cursor
  document.body.style.userSelect = 'none'
}
