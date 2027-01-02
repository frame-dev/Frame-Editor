class Demo
  def value
    ["Coding", "Gaming"].map(&:upcase)
  end
end

demo = Demo.new
puts demo.value