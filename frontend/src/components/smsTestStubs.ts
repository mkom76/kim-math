// Lightweight Element Plus controls for SMS interaction tests.
export const smsTestStubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElDialog: { props: ['modelValue'], template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>' },
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElInput: {
    props: ['modelValue', 'placeholder', 'type', 'disabled'], emits: ['update:modelValue'],
    template: '<input :type="type" :value="modelValue" :placeholder="placeholder" :disabled="disabled" @input="$emit(\'update:modelValue\', $event.target.value)" />',
  },
  ElSelect: {
    props: ['modelValue', 'disabled'], emits: ['update:modelValue'],
    template: '<select :value="modelValue" :disabled="disabled" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>',
  },
  ElOption: { props: ['value', 'label'], template: '<option :value="value">{{ label }}</option>' },
  ElButton: { props: ['disabled'], template: '<button type="button" :disabled="disabled"><slot /></button>' },
  ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}</div>' },
  ElTag: { template: '<span><slot /></span>' },
  ElTable: true,
  ElTableColumn: true,
}
